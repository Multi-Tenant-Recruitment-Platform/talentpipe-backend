from typing import Annotated

from fastapi import APIRouter, Depends, File, UploadFile

from app.api.upload_extraction import extract_document_bounded, read_bounded_cv_bytes
from app.config import get_settings
from app.dependencies import get_extractor_factory
from app.extraction.extractor import DocumentExtractorFactory
from app.models.extraction_response import ExtractionResponse

router = APIRouter()


@router.post("/extract", response_model=ExtractionResponse)
async def extract_cv_text(
    file: Annotated[UploadFile, File(...)],
    factory: Annotated[DocumentExtractorFactory, Depends(get_extractor_factory)],
) -> ExtractionResponse:
    """Extract normalized plain text on a dedicated worker pool with a hard total timeout."""
    settings = get_settings()
    content = await read_bounded_cv_bytes(file, settings)
    return await extract_document_bounded(content, factory, settings)
