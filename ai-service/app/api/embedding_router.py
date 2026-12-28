import asyncio
import logging
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException

from app.config import get_settings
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
    """Generate a normalized embedding vector, retrying transient upstream errors before 502.

    All attempts together stay within `llm_timeout_seconds`, so that the caller
    gets an answer before it stops waiting (30 s in the backend).
    """
    try:
        async with asyncio.timeout(get_settings().llm_timeout_seconds):
            return await _execute_with_retry(service, request)
    except InvalidEmbeddingInputError as exc:
        raise _invalid_input_error(exc) from exc
    except (EmbeddingGenerationError, TimeoutError) as exc:
        raise _embedding_failed_error(exc) from exc


async def _execute_with_retry(
    service: EmbeddingService,
    request: EmbeddingRequest,
) -> EmbeddingResponse:
    for attempt in range(1, MAX_ATTEMPTS):
        try:
            return await service.generate(request)
        except EmbeddingGenerationError as exc:
            logger.warning(
                "Embedding attempt %d/%d failed for kind=%s (%s)",
                attempt,
                MAX_ATTEMPTS,
                request.kind,
                type(exc).__name__,
            )
            await asyncio.sleep(_RETRY_BACKOFF_SECONDS * attempt)
    return await service.generate(request)


def _invalid_input_error(exc: InvalidEmbeddingInputError) -> HTTPException:
    return HTTPException(
        status_code=422,
        detail={"error": "INVALID_INPUT", "message": str(exc)},
    )


def _embedding_failed_error(exc: EmbeddingGenerationError | TimeoutError) -> HTTPException:
    logger.error("Embedding failed within its attempts or time limit", exc_info=exc)
    return HTTPException(
        status_code=502,
        detail={
            "error": "EMBEDDING_FAILED",
            "message": "Embedding generation failed after retries.",
        },
    )
