import io
import math
import zipfile
from unittest.mock import patch

import pytest
from pydantic import SecretStr

from app.config import Settings
from app.exceptions import ExtractionError, NonRetryableEmbeddingError
from app.extraction.docx_extractor import DocxExtractor
from app.extraction.extractor import DocumentExtractorFactory
from app.extraction.limits import ExtractionLimits
from app.extraction.pdf_extractor import PdfLayoutExtractor
from app.extraction.text_normalizer import CvTextNormalizer
from app.llm.gemini_embedding_provider import normalize_embedding
from app.safety.injection_guard import PromptInjectionGuard
from app.safety.pii_redactor import CvPiiRedactor
from app.safety.text_pipeline import normalize_for_safety
from app.services.embedding_service import CvPreparationStrategy


def _build_docx_bytes(entries: dict[str, bytes]) -> bytes:
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", compression=zipfile.ZIP_DEFLATED) as archive:
        for name, content in entries.items():
            archive.writestr(name, content)
    return buf.getvalue()


async def test_health_omits_model_and_openapi_is_disabled(client):
    health = await client.get("/health")
    assert health.status_code == 200
    assert health.json() == {"status": "healthy"}

    openapi = await client.get("/openapi.json")
    assert openapi.status_code == 404


async def test_endpoints_fail_closed_when_api_key_unset(unauthenticated_client):
    settings = Settings(internal_api_key=SecretStr(""))
    with patch("app.middleware.security.get_settings", return_value=settings):
        response = await unauthenticated_client.post(
            "/api/v1/embed",
            json={"text": "Java engineer", "kind": "job"},
        )
    assert response.status_code == 503


async def test_endpoints_reject_missing_or_wrong_api_key(unauthenticated_client):
    settings = Settings(internal_api_key=SecretStr("expected-secret"))
    with patch("app.middleware.security.get_settings", return_value=settings):
        missing = await unauthenticated_client.post(
            "/api/v1/embed",
            json={"text": "Java engineer", "kind": "job"},
        )
        wrong = await unauthenticated_client.post(
            "/api/v1/embed",
            headers={"X-Internal-Api-Key": "wrong-secret"},
            json={"text": "Java engineer", "kind": "job"},
        )
    assert missing.status_code == 401
    assert wrong.status_code == 401


async def test_endpoints_accept_matching_api_key(unauthenticated_client, mock_embedding_service):
    from app.models.embedding_response import EmbeddingResponse

    mock_embedding_service.generate.return_value = EmbeddingResponse(
        embedding=[1.0, 0.0],
        model_version="gemini-embedding-001",
        dimensions=2,
    )
    settings = Settings(internal_api_key=SecretStr("expected-secret"))
    with patch("app.middleware.security.get_settings", return_value=settings):
        response = await unauthenticated_client.post(
            "/api/v1/embed",
            headers={"X-Internal-Api-Key": "expected-secret"},
            json={"text": "Java engineer", "kind": "job"},
        )
    assert response.status_code == 200


async def test_embedding_router_does_not_retry_non_retryable_error(client, mock_embedding_service):
    mock_embedding_service.generate.side_effect = NonRetryableEmbeddingError("bad config")
    response = await client.post("/api/v1/embed", json={"text": "Java", "kind": "job"})
    assert response.status_code == 422
    assert mock_embedding_service.generate.await_count == 1


async def test_oversized_content_length_rejected_by_middleware(client):
    response = await client.post(
        "/api/v1/extract",
        headers={"Content-Length": str(50 * 1024 * 1024)},
        content=b"small",
    )
    assert response.status_code == 413


async def test_extract_hides_internal_parser_error_message(client, mock_extractor_factory):
    mock_extractor_factory.extract.side_effect = ExtractionError("lxml internal /tmp/secret path")
    response = await client.post(
        "/api/v1/extract",
        files={"file": ("cv.pdf", b"%PDF-1.4 sample", "application/pdf")},
    )
    assert response.status_code == 422
    assert "/tmp/secret" not in response.text


def test_cv_preparation_normalizes_before_pii_redaction():
    strategy = CvPreparationStrategy(
        pii_redactor=CvPiiRedactor(),
        injection_guard=PromptInjectionGuard(),
        max_chars=8_000,
    )
    obfuscated = "alice\u200b@example\x00.com\nSenior Java Engineer"
    prepared = strategy.prepare(obfuscated)
    assert "alice@example.com" not in prepared.text
    assert "[EMAIL_REDACTED]" in prepared.text


def test_normalize_for_safety_strips_unicode_tag_and_bidi_chars():
    dirty = "Hello\u202e\U000e0041\u200bWorld"
    assert normalize_for_safety(dirty) == "HelloWorld"


def test_normalize_embedding_handles_large_values_without_overflow():
    values = [1e200, 1e200]
    normalized = normalize_embedding(values, 2)
    assert all(math.isfinite(v) for v in normalized)
    assert math.isclose(math.sqrt(sum(v * v for v in normalized)), 1.0, rel_tol=1e-9)


def test_magic_bytes_reject_plain_pk_prefix():
    normalizer = CvTextNormalizer()
    factory = DocumentExtractorFactory(
        pdf_extractor=PdfLayoutExtractor(normalizer),
        docx_extractor=DocxExtractor(normalizer),
    )
    with pytest.raises(Exception):
        factory.extract(b"PKnot-a-docx")


def test_docx_extractor_rejects_missing_ooxml_parts():
    extractor = DocxExtractor(CvTextNormalizer())
    data = _build_docx_bytes({"evil.txt": b"hello"})
    with pytest.raises(ExtractionError, match="OOXML"):
        extractor.extract(data)


def test_docx_extractor_rejects_macros_and_doctype():
    extractor = DocxExtractor(CvTextNormalizer())
    macro_doc = _build_docx_bytes(
        {
            "[Content_Types].xml": b"<Types/>",
            "word/document.xml": b"<w:document/>",
            "word/vbaProject.bin": b"macro",
        }
    )
    with pytest.raises(ExtractionError, match="Macro"):
        extractor.extract(macro_doc)

    dtd_doc = _build_docx_bytes(
        {
            "[Content_Types].xml": b"<Types/>",
            "word/document.xml": b"<!DOCTYPE foo [<!ENTITY x 'y'>]><w:document/>",
        }
    )
    with pytest.raises(ExtractionError, match="Unsafe XML"):
        extractor.extract(dtd_doc)


def test_docx_extractor_rejects_high_compression_ratio():
    limits = ExtractionLimits(max_docx_compression_ratio=5, max_docx_entry_bytes=5 * 1024 * 1024)
    extractor = DocxExtractor(CvTextNormalizer(), limits=limits)
    data = _build_docx_bytes(
        {
            "[Content_Types].xml": b"<Types/>",
            "word/document.xml": b"<w:t>" + (b"A" * 50_000) + b"</w:t>",
        }
    )
    with pytest.raises(ExtractionError, match="compression ratio"):
        extractor.extract(data)
