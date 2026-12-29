import asyncio
import logging
from concurrent.futures import ThreadPoolExecutor

from fastapi import HTTPException, UploadFile

from app.config import Settings
from app.exceptions import (
    ExtractionError,
    TransientExtractionError,
    UnsupportedDocumentFormatError,
)
from app.extraction.extractor import DocumentExtractorFactory
from app.models.extraction_response import ExtractionResponse

logger = logging.getLogger(__name__)

# Dedicated bounded pool so slow OCR work can never starve FastAPI's default threadpool.
EXTRACTION_EXECUTOR = ThreadPoolExecutor(max_workers=4, thread_name_prefix="cv-extract")


async def read_bounded_cv_bytes(file: UploadFile, settings: Settings) -> bytes:
    """Read uploaded CV bytes capped strictly at max_cv_upload_bytes + 1."""
    max_bytes = settings.max_cv_upload_bytes
    content = await file.read(max_bytes + 1)
    if len(content) > max_bytes:
        raise HTTPException(status_code=413, detail="Uploaded CV exceeds 5 MB limit")
    return content


async def extract_document_bounded(
    content: bytes,
    factory: DocumentExtractorFactory,
    settings: Settings,
) -> ExtractionResponse:
    """Run synchronous PDF/DOCX extraction off the event loop with a hard timeout."""
    loop = asyncio.get_running_loop()
    try:
        return await asyncio.wait_for(
            loop.run_in_executor(EXTRACTION_EXECUTOR, factory.extract, content),
            timeout=settings.extraction_timeout_seconds,
        )
    except TimeoutError:
        logger.warning(
            "Document extraction timed out after %.1fs", settings.extraction_timeout_seconds
        )
        raise HTTPException(
            status_code=504, detail="Document extraction timed out; retry later."
        ) from None
    except TransientExtractionError as exc:
        logger.warning("Transient extraction failure (%s)", exc)
        raise HTTPException(
            status_code=503, detail="Document extraction temporarily unavailable; retry later."
        ) from None
    except UnsupportedDocumentFormatError as exc:
        raise HTTPException(status_code=415, detail=str(exc)) from exc
    except ExtractionError as exc:
        raise HTTPException(status_code=422, detail=str(exc)) from exc


def shutdown_extraction_executor() -> None:
    """Cancel queued extraction work cleanly during container shutdown."""
    EXTRACTION_EXECUTOR.shutdown(wait=False, cancel_futures=True)
