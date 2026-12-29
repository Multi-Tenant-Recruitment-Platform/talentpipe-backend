import io
import zipfile
from unittest.mock import AsyncMock, patch

import docx
import pymupdf
import pytest
from httpx import ASGITransport, AsyncClient

from app.config import Settings
from app.dependencies import get_cv_details_service, get_extractor_factory
from app.exceptions import DetailsExtractionError
from app.extraction.docx_extractor import DocxExtractor
from app.extraction.extractor import DocumentExtractorFactory
from app.extraction.pdf_extractor import PdfLayoutExtractor
from app.extraction.text_normalizer import CvTextNormalizer
from app.llm.cv_details_provider import CvDetailsProvider
from app.main import app
from app.models.cv_details_response import (
    CvEducationEntry,
    CvExperienceEntry,
    ExtractedCvFields,
)
from app.safety.injection_guard import PromptInjectionGuard
from app.services.cv_details_service import CvDetailsService


def _real_factory() -> DocumentExtractorFactory:
    normalizer = CvTextNormalizer()
    return DocumentExtractorFactory(
        pdf_extractor=PdfLayoutExtractor(normalizer),
        docx_extractor=DocxExtractor(normalizer),
    )


def _build_pdf_cv() -> bytes:
    doc = pymupdf.open()
    page = doc.new_page(width=595, height=842)
    page.insert_htmlbox(
        pymupdf.Rect(40, 60, 550, 320),
        "<h1>Kasun Silva</h1>"
        "<p>Email: kasun@example.com | Phone: +94 77 123 4567 | Colombo</p>"
        "<h2>Summary</h2><p>Senior Java and Spring Boot backend engineer.</p>"
        "<h2>Skills</h2><p>Java, Spring Boot, PostgreSQL, Docker</p>",
    )
    return doc.tobytes()


def _build_blank_pdf() -> bytes:
    doc = pymupdf.open()
    doc.new_page()
    return doc.tobytes()


def _build_docx_cv() -> bytes:
    document = docx.Document()
    document.sections[0].header.paragraphs[0].text = "Nethmi Perera | nethmi@example.com"
    document.add_paragraph("Colombo, Sri Lanka | +94 71 987 6543")
    document.add_paragraph("Full-stack engineer with 4 years building Python and React systems.")
    table = document.add_table(rows=1, cols=2)
    table.cell(0, 0).text = "Skills"
    table.cell(0, 1).text = "Python, FastAPI, React, PostgreSQL"
    buf = io.BytesIO()
    document.save(buf)
    return buf.getvalue()


def _build_corrupt_docx() -> bytes:
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as zf:
        zf.writestr("[Content_Types].xml", "<broken")
    return buf.getvalue()


@pytest.mark.asyncio
@pytest.mark.parametrize(
    ("filename", "content_factory", "mime_type", "expected_format", "expected_name"),
    [
        ("cv.pdf", _build_pdf_cv, "application/pdf", "PDF", "Kasun Silva"),
        (
            "cv.docx",
            _build_docx_cv,
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "DOCX",
            "Nethmi Perera",
        ),
    ],
    ids=["pdf", "docx"],
)
async def test_extract_details_handles_real_pdf_and_word_cvs(
    filename: str,
    content_factory,
    mime_type: str,
    expected_format: str,
    expected_name: str,
):
    content = content_factory()
    provider = AsyncMock(spec=CvDetailsProvider)
    provider.model_version.return_value = "gemini-2.5-flash"
    provider.extract_fields.return_value = ExtractedCvFields(
        full_name=expected_name,
        email="person@example.com",
        skills=["Java", "PostgreSQL"],
        experience=[CvExperienceEntry(title="Engineer", company="Acme")],
        education=[CvEducationEntry(degree="BSc", institution="UoM", graduation_year=2021)],
    )
    app.dependency_overrides[get_extractor_factory] = _real_factory
    app.dependency_overrides[get_cv_details_service] = lambda: CvDetailsService(
        provider, PromptInjectionGuard()
    )
    try:
        async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
            response = await client.post(
                "/api/v1/extract-details",
                files={"file": (filename, content, mime_type)},
            )
    finally:
        app.dependency_overrides.clear()

    assert response.status_code == 200
    body = response.json()
    assert body["format"] == expected_format
    assert body["empty_or_scanned"] is False
    assert body["details_extracted"] is True
    assert body["full_name"] == expected_name
    assert body["phone"] is None
    assert body["certifications"] == []
    assert body["skills"] == ["Java", "PostgreSQL"]
    assert body["education"][0]["institution"] == "UoM"
    provider.extract_fields.assert_awaited_once()


@pytest.mark.asyncio
async def test_extract_details_returns_empty_fields_without_llm_for_blank_pdf():
    provider = AsyncMock(spec=CvDetailsProvider)
    app.dependency_overrides[get_extractor_factory] = _real_factory
    app.dependency_overrides[get_cv_details_service] = lambda: CvDetailsService(
        provider, PromptInjectionGuard()
    )
    try:
        async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
            response = await client.post(
                "/api/v1/extract-details",
                files={"file": ("scan.pdf", _build_blank_pdf(), "application/pdf")},
            )
    finally:
        app.dependency_overrides.clear()

    assert response.status_code == 200
    body = response.json()
    assert body["empty_or_scanned"] is True
    assert body["details_extracted"] is False
    assert body["full_name"] is None
    assert body["skills"] == []
    provider.extract_fields.assert_not_awaited()


@pytest.mark.asyncio
@pytest.mark.parametrize(
    ("filename", "content_factory", "mime_type", "expected_status"),
    [
        ("notes.txt", lambda: b"plain text cv", "text/plain", 415),
        ("corrupt.pdf", lambda: b"%PDF-1.4\nnot-a-valid-pdf", "application/pdf", 422),
        (
            "corrupt.docx",
            _build_corrupt_docx,
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            422,
        ),
        (
            "huge.pdf",
            lambda: b"%PDF-1.4\n" + (b"A" * (5 * 1024 * 1024 + 5)),
            "application/pdf",
            413,
        ),
    ],
    ids=["unsupported_txt", "corrupt_pdf", "corrupt_docx", "oversized_pdf"],
)
async def test_extract_details_rejects_unreadable_and_oversized_files(
    filename: str, content_factory, mime_type: str, expected_status: int
):
    content = content_factory()
    provider = AsyncMock(spec=CvDetailsProvider)
    app.dependency_overrides[get_extractor_factory] = _real_factory
    app.dependency_overrides[get_cv_details_service] = lambda: CvDetailsService(
        provider, PromptInjectionGuard()
    )
    try:
        async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
            response = await client.post(
                "/api/v1/extract-details",
                files={"file": (filename, content, mime_type)},
            )
    finally:
        app.dependency_overrides.clear()

    assert response.status_code == expected_status
    provider.extract_fields.assert_not_awaited()


@pytest.mark.asyncio
async def test_extract_details_maps_provider_failure_to_503():
    provider = AsyncMock(spec=CvDetailsProvider)
    provider.extract_fields.side_effect = DetailsExtractionError("Gemini unavailable")
    app.dependency_overrides[get_extractor_factory] = _real_factory
    app.dependency_overrides[get_cv_details_service] = lambda: CvDetailsService(
        provider, PromptInjectionGuard()
    )
    try:
        with patch(
            "app.api.cv_details_router.get_settings",
            return_value=Settings(extraction_timeout_seconds=5.0),
        ):
            async with AsyncClient(
                transport=ASGITransport(app=app), base_url="http://test"
            ) as client:
                response = await client.post(
                    "/api/v1/extract-details",
                    files={"file": ("cv.pdf", _build_pdf_cv(), "application/pdf")},
                )
    finally:
        app.dependency_overrides.clear()

    assert response.status_code == 503
