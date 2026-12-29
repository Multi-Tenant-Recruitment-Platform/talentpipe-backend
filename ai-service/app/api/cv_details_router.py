import logging
from typing import Annotated

from fastapi import APIRouter, Depends, File, HTTPException, UploadFile

from app.api.upload_extraction import extract_document_bounded, read_bounded_cv_bytes
from app.config import get_settings
from app.dependencies import get_cv_details_service, get_extractor_factory
from app.exceptions import DetailsExtractionError
from app.extraction.extractor import DocumentExtractorFactory
from app.models.cv_details_response import CvDetailsResponse
from app.services.cv_details_service import CvDetailsService

router = APIRouter()
logger = logging.getLogger(__name__)


@router.post("/extract-details", response_model=CvDetailsResponse)
async def extract_cv_details(
    file: Annotated[UploadFile, File(...)],
    factory: Annotated[DocumentExtractorFactory, Depends(get_extractor_factory)],
    details_service: Annotated[CvDetailsService, Depends(get_cv_details_service)],
) -> CvDetailsResponse:
    """Extract separate structured CV fields from PDF/DOCX uploads without calling LLM on scans."""
    settings = get_settings()
    content = await read_bounded_cv_bytes(file, settings)
    extraction = await extract_document_bounded(content, factory, settings)
    try:
        return await details_service.extract_details(extraction)
    except DetailsExtractionError as exc:
        logger.warning("CV details extraction failed (%s)", exc)
        raise HTTPException(
            status_code=503, detail="CV details extraction temporarily unavailable; retry later."
        ) from None
