import asyncio
import time
from unittest.mock import MagicMock, patch

import pytest

from app.config import Settings
from app.exceptions import (
    ExtractionError,
    TransientExtractionError,
    UnsupportedDocumentFormatError,
)
from app.models.extraction_response import ExtractionResponse


@pytest.mark.asyncio
async def test_extract_endpoint_returns_extracted_text(client, mock_extractor_factory):
    mock_extractor_factory.extract.return_value = ExtractionResponse(
        extracted_text="Senior Java Developer with Spring Boot and PostgreSQL expertise.",
        char_count=62,
        page_count=1,
        format="PDF",
        extractor="pymupdf4llm",
        empty_or_scanned=False,
    )

    response = await client.post(
        "/api/v1/extract",
        files={"file": ("cv.pdf", b"%PDF-1.4\nfake-bytes", "application/pdf")},
    )

    assert response.status_code == 200
    assert response.json()["format"] == "PDF"
    assert response.json()["empty_or_scanned"] is False


@pytest.mark.asyncio
async def test_extract_endpoint_rejects_unsupported_media_with_415(client, mock_extractor_factory):
    mock_extractor_factory.extract.side_effect = UnsupportedDocumentFormatError(
        "Unsupported file format"
    )

    response = await client.post(
        "/api/v1/extract",
        files={"file": ("cv.txt", b"plain text", "text/plain")},
    )

    assert response.status_code == 415


@pytest.mark.asyncio
async def test_extract_endpoint_rejects_oversized_upload_with_413(client, mock_extractor_factory):
    oversized = b"%PDF-1.4\n" + (b"A" * (5 * 1024 * 1024 + 10))
    mock_extractor_factory.extract = MagicMock()

    response = await client.post(
        "/api/v1/extract",
        files={"file": ("huge.pdf", oversized, "application/pdf")},
    )

    assert response.status_code == 413
    mock_extractor_factory.extract.assert_not_called()


@pytest.mark.asyncio
async def test_extract_endpoint_maps_corrupt_file_to_422(client, mock_extractor_factory):
    mock_extractor_factory.extract.side_effect = ExtractionError("Corrupt PDF structure")

    response = await client.post(
        "/api/v1/extract",
        files={"file": ("broken.pdf", b"%PDF-broken", "application/pdf")},
    )

    assert response.status_code == 422


@pytest.mark.asyncio
async def test_extract_endpoint_maps_transient_ocr_error_to_503(client, mock_extractor_factory):
    mock_extractor_factory.extract.side_effect = TransientExtractionError("Gemini 503")

    response = await client.post(
        "/api/v1/extract",
        files={"file": ("scan.pdf", b"%PDF-1.4", "application/pdf")},
    )

    assert response.status_code == 503


@pytest.mark.asyncio
async def test_extract_endpoint_runs_off_event_loop_and_times_out_with_504(
    client, mock_extractor_factory
):
    def slow_extract(_content: bytes):
        time.sleep(0.35)
        return ExtractionResponse(
            extracted_text="late",
            char_count=4,
            page_count=1,
            format="PDF",
            extractor="ocr",
            empty_or_scanned=False,
        )

    mock_extractor_factory.extract.side_effect = slow_extract
    settings = Settings(extraction_timeout_seconds=0.15)
    with patch("app.api.extraction_router.get_settings", return_value=settings):
        extract_task = asyncio.create_task(
            client.post(
                "/api/v1/extract",
                files={"file": ("scan.pdf", b"%PDF-1.4", "application/pdf")},
            )
        )
        await asyncio.sleep(0.03)
        t0 = time.perf_counter()
        health = await client.get("/health")
        health_ms = (time.perf_counter() - t0) * 1000
        response = await extract_task

    assert health.status_code == 200
    assert health_ms < 100.0
    assert response.status_code == 504
