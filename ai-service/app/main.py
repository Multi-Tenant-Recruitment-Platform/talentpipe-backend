from collections.abc import AsyncIterator
from contextlib import asynccontextmanager

from fastapi import FastAPI

from app.api.cv_details_router import router as cv_details_router
from app.api.embedding_router import router as embedding_router
from app.api.extraction_router import router as extraction_router
from app.api.upload_extraction import shutdown_extraction_executor
from app.config import get_settings
from app.dependencies import get_cv_details_service, get_embedding_service


@asynccontextmanager
async def lifespan(_: FastAPI) -> AsyncIterator[None]:
    """Ensure initialized provider transports and worker pools close cleanly on shutdown."""
    yield
    if get_embedding_service.cache_info().currsize > 0:
        await get_embedding_service().aclose()
    if get_cv_details_service.cache_info().currsize > 0:
        await get_cv_details_service().aclose()
    shutdown_extraction_executor()


app = FastAPI(
    title="TalentPipe AI Service",
    version="1.0.0",
    docs_url=None,
    redoc_url=None,
    lifespan=lifespan,
)
app.include_router(extraction_router, prefix="/api/v1")
app.include_router(cv_details_router, prefix="/api/v1")
app.include_router(embedding_router, prefix="/api/v1")


@app.get("/health")
async def health_check() -> dict[str, str]:
    """Internal readiness probe for Docker Compose healthcheck."""
    return {
        "status": "healthy",
        "service": "ai-service",
        "model": get_settings().gemini_embedding_model_name,
    }
