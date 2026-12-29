import logging
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager

from fastapi import Depends, FastAPI

from app.api.embedding_router import router as embedding_router
from app.api.extraction_router import router as extraction_router
from app.config import get_settings
from app.dependencies import get_embedding_service
from app.middleware.security import (
    BodySizeLimitMiddleware,
    default_max_request_bytes,
    verify_internal_api_key,
)


def _configure_logging() -> None:
    level_name = get_settings().log_level
    logging.basicConfig(
        level=getattr(logging, level_name, logging.INFO),
        format="%(asctime)s %(levelname)s %(name)s: %(message)s",
    )


@asynccontextmanager
async def lifespan(_: FastAPI) -> AsyncIterator[None]:
    """Configure logging on startup and close async provider transports cleanly on shutdown."""
    _configure_logging()
    yield
    await get_embedding_service().aclose()


app = FastAPI(
    title="TalentPipe AI Service",
    version="1.0.0",
    docs_url=None,
    redoc_url=None,
    openapi_url=None,
    lifespan=lifespan,
)
app.add_middleware(
    BodySizeLimitMiddleware,
    max_body_bytes=default_max_request_bytes(get_settings().max_cv_upload_bytes),
)
app.include_router(
    extraction_router,
    prefix="/api/v1",
    dependencies=[Depends(verify_internal_api_key)],
)
app.include_router(
    embedding_router,
    prefix="/api/v1",
    dependencies=[Depends(verify_internal_api_key)],
)


@app.get("/health")
async def health_check() -> dict[str, str]:
    """Minimal internal readiness probe (does not disclose model or config details)."""
    return {"status": "healthy"}
