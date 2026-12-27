from unittest.mock import AsyncMock, MagicMock

import pytest
from httpx import ASGITransport, AsyncClient

from app.dependencies import get_embedding_service, get_extractor_factory
from app.extraction.extractor import DocumentExtractorFactory
from app.main import app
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
    """FastAPI AsyncClient with mocked dependencies — no API key needed."""
    app.dependency_overrides[get_extractor_factory] = lambda: mock_extractor_factory
    app.dependency_overrides[get_embedding_service] = lambda: mock_embedding_service
    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as async_client:
        yield async_client
    app.dependency_overrides.clear()
