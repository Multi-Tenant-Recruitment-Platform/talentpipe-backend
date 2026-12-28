import asyncio
import math
from types import SimpleNamespace
from unittest.mock import AsyncMock

import httpx
import pytest
from google.genai import errors as genai_errors

from app.exceptions import EmbeddingGenerationError
from app.llm.gemini_embedding_provider import (
    GeminiEmbeddingConfig,
    GeminiEmbeddingProvider,
    normalize_embedding,
)


def _attach_fake_client(provider: GeminiEmbeddingProvider, embed_mock: AsyncMock) -> AsyncMock:
    aclose_mock = AsyncMock()
    provider._client = SimpleNamespace(
        aio=SimpleNamespace(
            models=SimpleNamespace(embed_content=embed_mock),
            aclose=aclose_mock,
        )
    )
    return aclose_mock


def test_normalize_embedding_scales_vector_to_unit_length():
    normalized = normalize_embedding([3.0, 4.0], 2)

    assert math.isclose(normalized[0], 0.6, rel_tol=1e-6)
    assert math.isclose(normalized[1], 0.8, rel_tol=1e-6)
    assert math.isclose(sum(v * v for v in normalized), 1.0, rel_tol=1e-6)


@pytest.mark.parametrize(
    ("values", "expected_dims", "message"),
    [
        ([1.0, 2.0], 3, "Expected 3"),
        ([1.0, float("nan")], 2, "non-finite"),
        ([1.0, float("inf")], 2, "non-finite"),
        ([0.0, 0.0], 2, "zero norm"),
    ],
)
def test_normalize_embedding_rejects_invalid_vectors(values, expected_dims, message):
    with pytest.raises(EmbeddingGenerationError, match=message):
        normalize_embedding(values, expected_dims)


@pytest.mark.parametrize(
    ("model_name", "output_dimensions", "timeout_seconds", "message"),
    [
        ("   ", 2, 1.0, "model_name"),
        ("gemini-embedding-001", 0, 1.0, "output_dimensions"),
        ("gemini-embedding-001", 2, 0.0, "timeout_seconds"),
    ],
)
def test_config_rejects_invalid_values(
    model_name: str,
    output_dimensions: int,
    timeout_seconds: float,
    message: str,
):
    with pytest.raises(ValueError, match=message):
        GeminiEmbeddingConfig(
            model_name=model_name,
            output_dimensions=output_dimensions,
            timeout_seconds=timeout_seconds,
        )


@pytest.mark.asyncio
async def test_embed_raises_when_api_key_missing():
    provider = GeminiEmbeddingProvider(
        api_key="",
        config=GeminiEmbeddingConfig(output_dimensions=2),
    )

    with pytest.raises(EmbeddingGenerationError, match="GEMINI_API_KEY"):
        await provider.embed("Java developer", "RETRIEVAL_DOCUMENT")

    await provider.aclose()


@pytest.mark.asyncio
async def test_embed_returns_normalized_vector_and_closes_client():
    provider = GeminiEmbeddingProvider(
        api_key="",
        config=GeminiEmbeddingConfig(model_name="gemini-embedding-001", output_dimensions=2),
    )
    embed_mock = AsyncMock(
        return_value=SimpleNamespace(embeddings=[SimpleNamespace(values=[3.0, 4.0])])
    )
    aclose_mock = _attach_fake_client(provider, embed_mock)

    vector = await provider.embed("Senior Java Engineer", "SEMANTIC_SIMILARITY")
    await provider.aclose()

    assert provider.model_version() == "gemini-embedding-001"
    assert provider.dimensions() == 2
    assert math.isclose(vector[0], 0.6, rel_tol=1e-6)
    assert math.isclose(vector[1], 0.8, rel_tol=1e-6)
    aclose_mock.assert_awaited_once()


@pytest.mark.asyncio
async def test_embed_enforces_request_timeout():
    provider = GeminiEmbeddingProvider(
        api_key="",
        config=GeminiEmbeddingConfig(output_dimensions=2, timeout_seconds=0.02),
    )

    async def _slow_embed(**_kwargs):
        await asyncio.sleep(0.2)

    _attach_fake_client(provider, AsyncMock(side_effect=_slow_embed))

    with pytest.raises(EmbeddingGenerationError, match="TimeoutError"):
        await provider.embed("Senior Java Engineer", "SEMANTIC_SIMILARITY")


@pytest.mark.asyncio
async def test_embed_wraps_empty_and_transport_errors():
    provider = GeminiEmbeddingProvider(
        api_key="",
        config=GeminiEmbeddingConfig(output_dimensions=2),
    )
    empty_mock = AsyncMock(return_value=SimpleNamespace(embeddings=[]))
    _attach_fake_client(provider, empty_mock)
    with pytest.raises(EmbeddingGenerationError, match="empty"):
        await provider.embed("text", "RETRIEVAL_DOCUMENT")

    timeout_mock = AsyncMock(side_effect=TimeoutError("timed out"))
    _attach_fake_client(provider, timeout_mock)
    with pytest.raises(EmbeddingGenerationError, match="TimeoutError"):
        await provider.embed("text", "RETRIEVAL_DOCUMENT")

    api_error = genai_errors.APIError(503, {"error": {"message": "unavailable"}})
    api_mock = AsyncMock(side_effect=api_error)
    _attach_fake_client(provider, api_mock)
    with pytest.raises(EmbeddingGenerationError, match="503"):
        await provider.embed("text", "RETRIEVAL_DOCUMENT")


@pytest.mark.asyncio
@pytest.mark.parametrize("failure", [httpx.ConnectError("refused"), httpx.ReadTimeout("slow")])
async def test_embed_wraps_network_failures_so_they_are_retried(failure):
    provider = GeminiEmbeddingProvider(
        api_key="",
        config=GeminiEmbeddingConfig(output_dimensions=2),
    )
    _attach_fake_client(provider, AsyncMock(side_effect=failure))

    with pytest.raises(EmbeddingGenerationError, match="transport"):
        await provider.embed("text", "SEMANTIC_SIMILARITY")
