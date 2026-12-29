import asyncio
import logging
from typing import Annotated

from fastapi import APIRouter, Depends, File, HTTPException, UploadFile

from app.config import get_settings
from app.dependencies import get_extractor_factory
from app.exceptions import ExtractionError, UnsupportedDocumentFormatError
from app.extraction.extractor import DocumentExtractorFactory
from app.models.extraction_response import ExtractionResponse

router = APIRouter()
logger = logging.getLogger(__name__)


@router.post("/extract", response_model=ExtractionResponse)
async def extract_cv_text(
    file: Annotated[UploadFile, File(...)],
    factory: Annotated[DocumentExtractorFactory, Depends(get_extractor_factory)],
) -> ExtractionResponse:
    """Extract normalized plain text from PDF/DOCX uploads without blocking the event loop."""
    settings = get_settings()
    max_bytes = settings.max_cv_upload_bytes
    content = await file.read(max_bytes + 1)
    if len(content) > max_bytes:
        limit_mb = max_bytes / (1024 * 1024)
        raise HTTPException(status_code=413, detail=f"Uploaded CV exceeds {limit_mb:g} MB limit")

    try:
        return await asyncio.wait_for(
            asyncio.to_thread(factory.extract, content),
            timeout=settings.extraction_timeout_seconds,
        )
    except TimeoutError:
        logger.warning("Document extraction timed out after %.1fs", settings.extraction_timeout_seconds)
        raise HTTPException(status_code=422, detail="Document extraction timed out.") from None
    except UnsupportedDocumentFormatError:
        raise HTTPException(status_code=415, detail="Unsupported file format; expected PDF or DOCX.") from None
    except ExtractionError as exc:
        logger.warning("Document extraction rejected (%s)", type(exc).__name__)
        raise HTTPException(status_code=422, detail="Document could not be parsed safely.") from None
