import asyncio
import logging
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException

from app.dependencies import get_embedding_service
from app.exceptions import EmbeddingGenerationError, InvalidEmbeddingInputError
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
    """Generate a normalized embedding vector, retrying transient upstream errors before 502."""
    last_error: Exception | None = None
    for attempt in range(1, MAX_ATTEMPTS + 1):
        try:
            return await service.generate(request)
        except InvalidEmbeddingInputError as exc:
            raise HTTPException(
                status_code=422,
                detail={"error": "INVALID_INPUT", "message": str(exc)},
            ) from exc
        except EmbeddingGenerationError as exc:
            last_error = exc
            logger.warning(
                "Embedding attempt %d/%d failed for kind=%s (%s)",
                attempt,
                MAX_ATTEMPTS,
                request.kind,
                type(exc).__name__,
            )
            if attempt < MAX_ATTEMPTS:
                await asyncio.sleep(_RETRY_BACKOFF_SECONDS * attempt)

    logger.error("All %d embedding attempts failed", MAX_ATTEMPTS, exc_info=last_error)
    raise HTTPException(
        status_code=502,
        detail={
            "error": "EMBEDDING_FAILED",
            "message": "Embedding generation failed after retries.",
        },
    )
