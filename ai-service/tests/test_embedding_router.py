import asyncio
from unittest.mock import AsyncMock

import pytest

from app.config import Settings
from app.exceptions import EmbeddingGenerationError, InvalidEmbeddingInputError
from app.models.embedding_response import EmbeddingResponse

VALID_PAYLOAD = {
    "text": "Senior Java Engineer with Spring Boot and PostgreSQL.",
    "kind": "job",
}

SAMPLE_RESPONSE = EmbeddingResponse(
    embedding=[0.6, 0.8],
    model_version="gemini-embedding-001",
    dimensions=2,
)


@pytest.mark.asyncio
async def test_health_check_returns_healthy(client):
    response = await client.get("/health")

    assert response.status_code == 200
    body = response.json()
    assert body["status"] == "healthy"
    assert body["service"] == "ai-service"
    assert body["model"] == "gemini-embedding-001"


@pytest.mark.asyncio
async def test_embed_returns_200_on_valid_request(client, mock_embedding_service):
    mock_embedding_service.generate.return_value = SAMPLE_RESPONSE

    response = await client.post("/api/v1/embed", json=VALID_PAYLOAD)

    assert response.status_code == 200
    body = response.json()
    assert body["model_version"] == "gemini-embedding-001"
    assert body["dimensions"] == 2
    assert body["embedding"] == [0.6, 0.8]


@pytest.mark.asyncio
@pytest.mark.parametrize(
    "payload",
    [
        {"text": "", "kind": "cv"},
        {"text": "   \t\n", "kind": "cv"},
        {"text": "\x00  ", "kind": "job"},
        {"text": "Java", "kind": "video"},
    ],
)
async def test_embed_returns_422_for_invalid_payload(client, payload):
    response = await client.post("/api/v1/embed", json=payload)

    assert response.status_code == 422


@pytest.mark.asyncio
async def test_embed_returns_immediate_422_on_invalid_sanitized_input(
    client,
    mock_embedding_service,
):
    mock_embedding_service.generate.side_effect = InvalidEmbeddingInputError(
        "Text is empty after sanitization"
    )

    response = await client.post("/api/v1/embed", json=VALID_PAYLOAD)

    assert response.status_code == 422
    assert response.json()["detail"]["error"] == "INVALID_INPUT"
    assert mock_embedding_service.generate.await_count == 1


@pytest.mark.asyncio
async def test_embed_recovers_after_transient_error(
    client,
    mock_embedding_service,
    monkeypatch,
):
    monkeypatch.setattr("app.api.embedding_router.asyncio.sleep", AsyncMock())
    mock_embedding_service.generate.side_effect = [
        EmbeddingGenerationError("temporary outage"),
        SAMPLE_RESPONSE,
    ]

    response = await client.post("/api/v1/embed", json=VALID_PAYLOAD)

    assert response.status_code == 200
    assert mock_embedding_service.generate.await_count == 2


@pytest.mark.asyncio
async def test_embed_returns_502_when_retries_exhausted(
    client,
    mock_embedding_service,
    monkeypatch,
):
    monkeypatch.setattr("app.api.embedding_router.asyncio.sleep", AsyncMock())
    mock_embedding_service.generate.side_effect = EmbeddingGenerationError("quota exceeded")

    response = await client.post("/api/v1/embed", json=VALID_PAYLOAD)

    assert response.status_code == 502
    assert response.json()["detail"]["error"] == "EMBEDDING_FAILED"
    assert mock_embedding_service.generate.await_count == 3


@pytest.mark.asyncio
async def test_embed_gives_up_within_the_configured_time(
    client,
    mock_embedding_service,
    monkeypatch,
):
    """The backend stops waiting after 30 s, so a hung model call must end before that."""

    async def hang(_request):
        await asyncio.sleep(30)

    mock_embedding_service.generate.side_effect = hang
    monkeypatch.setattr(
        "app.api.embedding_router.get_settings",
        lambda: Settings(llm_timeout_seconds=0.05),
    )

    response = await asyncio.wait_for(client.post("/api/v1/embed", json=VALID_PAYLOAD), timeout=2)

    assert response.status_code == 502
    assert response.json()["detail"]["error"] == "EMBEDDING_FAILED"
