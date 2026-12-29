from unittest.mock import AsyncMock, MagicMock

import pytest
from httpx import ASGITransport, AsyncClient

from app.dependencies import get_embedding_service, get_extractor_factory
from app.extraction.extractor import DocumentExtractorFactory
from app.main import app
from app.middleware.security import verify_internal_api_key
from app.services.embedding_service import EmbeddingService


@pytest.fixture
def mock_extractor_factory():
    """Provides a mocked DocumentExtractorFactory for router HTTP tests."""
    return MagicMock(spec=DocumentExtractorFactory)


@pytest.fixture
def mock_embedding_service():
    """Provides a mocked EmbeddingService with zero real Gemini API calls."""
    return AsyncMock(spec=EmbeddingService)


@pytest.fixture
async def client(mock_extractor_factory, mock_embedding_service):
    """FastAPI AsyncClient with mocked dependencies and auth override for route tests."""
    app.dependency_overrides[get_extractor_factory] = lambda: mock_extractor_factory
    app.dependency_overrides[get_embedding_service] = lambda: mock_embedding_service
    app.dependency_overrides[verify_internal_api_key] = lambda: None
    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as async_client:
        yield async_client
    app.dependency_overrides.clear()


@pytest.fixture
async def unauthenticated_client(mock_extractor_factory, mock_embedding_service):
    """FastAPI AsyncClient with real verify_internal_api_key active."""
    app.dependency_overrides[get_extractor_factory] = lambda: mock_extractor_factory
    app.dependency_overrides[get_embedding_service] = lambda: mock_embedding_service
    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as async_client:
        yield async_client
    app.dependency_overrides.clear()
