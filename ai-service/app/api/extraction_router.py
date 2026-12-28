import asyncio
import logging
from concurrent.futures import ThreadPoolExecutor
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

# Dedicated bounded pool so slow OCR work can never starve FastAPI's default threadpool.
_EXTRACTION_EXECUTOR = ThreadPoolExecutor(max_workers=4, thread_name_prefix="cv-extract")


@router.post("/extract", response_model=ExtractionResponse)
async def extract_cv_text(
    file: Annotated[UploadFile, File(...)],
    factory: Annotated[DocumentExtractorFactory, Depends(get_extractor_factory)],
) -> ExtractionResponse:
    """Extract normalized plain text on a dedicated worker pool with a hard total timeout."""
    settings = get_settings()
    max_bytes = settings.max_cv_upload_bytes
    content = await file.read(max_bytes + 1)
    if len(content) > max_bytes:
        raise HTTPException(status_code=413, detail="Uploaded CV exceeds 5 MB limit")

    loop = asyncio.get_running_loop()
    try:
        return await asyncio.wait_for(
            loop.run_in_executor(_EXTRACTION_EXECUTOR, factory.extract, content),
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
