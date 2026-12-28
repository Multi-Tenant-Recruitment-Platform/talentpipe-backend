import asyncio
import logging
from typing import Annotated

from fastapi import APIRouter, Depends, File, HTTPException, UploadFile

from app.config import get_settings
from app.dependencies import get_extractor_factory
from app.exceptions import (
    ExtractionError,
    TransientExtractionError,
    UnsupportedDocumentFormatError,
)
from app.extraction.extractor import DocumentExtractorFactory
from app.models.extraction_response import ExtractionResponse

router = APIRouter()
logger = logging.getLogger(__name__)


@router.post("/extract", response_model=ExtractionResponse)
async def extract_cv_text(
    file: Annotated[UploadFile, File(...)],
    factory: Annotated[DocumentExtractorFactory, Depends(get_extractor_factory)],
) -> ExtractionResponse:
    """Extract normalized plain text off the event loop with a hard total time limit."""
    settings = get_settings()
    max_bytes = settings.max_cv_upload_bytes
    content = await file.read(max_bytes + 1)
    if len(content) > max_bytes:
        raise HTTPException(status_code=413, detail="Uploaded CV exceeds 5 MB limit")

    try:
        return await asyncio.wait_for(
            asyncio.to_thread(factory.extract, content),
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
