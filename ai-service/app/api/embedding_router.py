import asyncio
import logging
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException

from app.config import get_settings
from app.dependencies import get_embedding_service
from app.exceptions import EmbeddingGenerationError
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
    """Generate a normalized embedding vector, retrying transient upstream errors before 502.

    All attempts together stay within `llm_timeout_seconds`, so that the caller
    gets an answer before it stops waiting (30 s in the backend).
    """
    last_error: Exception | None = None
    try:
        async with asyncio.timeout(get_settings().llm_timeout_seconds):
            for attempt in range(1, MAX_ATTEMPTS + 1):
                try:
                    return await service.generate(request)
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
    except TimeoutError as exc:
        last_error = exc

    logger.error("Embedding failed within its attempts or time limit", exc_info=last_error)
    raise HTTPException(
        status_code=502,
        detail={
            "error": "EMBEDDING_FAILED",
            "message": "Embedding generation failed after retries.",
        },
    )
