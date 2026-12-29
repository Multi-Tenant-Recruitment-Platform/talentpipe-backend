import asyncio
import logging
import random
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException

from app.dependencies import get_embedding_service
from app.exceptions import EmbeddingGenerationError, NonRetryableEmbeddingError
from app.models.embedding_request import EmbeddingRequest
from app.models.embedding_response import EmbeddingResponse
from app.services.embedding_service import EmbeddingService

router = APIRouter()
logger = logging.getLogger(__name__)

MAX_ATTEMPTS = 3
_RETRY_BACKOFF_SECONDS = 0.25


@router.post("/embed", response_model=EmbeddingResponse)
async def generate_embedding(
    request: EmbeddingRequest,
    service: Annotated[EmbeddingService, Depends(get_embedding_service)],
) -> EmbeddingResponse:
    """Generate a normalized embedding vector, retrying only transient upstream failures."""
    last_error_type = ""
    for attempt in range(1, MAX_ATTEMPTS + 1):
        try:
            return await service.generate(request)
        except NonRetryableEmbeddingError as exc:
            logger.warning(
                "Non-retryable embedding failure for kind=%s (%s)",
                request.kind,
                type(exc).__name__,
            )
            raise HTTPException(
                status_code=422,
                detail={"error": "EMBEDDING_REJECTED", "message": "Embedding request could not be processed."},
            ) from None
        except EmbeddingGenerationError as exc:
            last_error_type = type(exc).__name__
            logger.warning(
                "Embedding attempt %d/%d failed for kind=%s (%s)",
                attempt,
                MAX_ATTEMPTS,
                request.kind,
                last_error_type,
            )
            if attempt < MAX_ATTEMPTS:
                delay = _RETRY_BACKOFF_SECONDS * attempt + random.uniform(0.0, 0.1)
                await asyncio.sleep(delay)

    logger.error("All %d embedding attempts failed (%s)", MAX_ATTEMPTS, last_error_type)
    raise HTTPException(
        status_code=502,
        detail={"error": "EMBEDDING_FAILED", "message": "Embedding generation failed after retries."},
    )
