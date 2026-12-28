import asyncio
import math
from dataclasses import dataclass

import httpx
from google import genai
from google.genai import errors as genai_errors
from google.genai import types

from app.exceptions import EmbeddingGenerationError
from app.llm.embedding_provider import EmbeddingProvider


@dataclass(frozen=True)
class GeminiEmbeddingConfig:
    """Validated configuration keeping GeminiEmbeddingProvider construction dyadic."""

    model_name: str = "gemini-embedding-001"
    output_dimensions: int = 768
    timeout_seconds: float = 8.0

    def __post_init__(self) -> None:
        if not self.model_name.strip():
            raise ValueError("model_name must not be blank")
        if self.output_dimensions <= 0:
            raise ValueError("output_dimensions must be positive")
        if self.timeout_seconds <= 0:
            raise ValueError("timeout_seconds must be positive")


def normalize_embedding(values: list[float], expected_dimensions: int) -> list[float]:
    """Validate dimensionality, finiteness, and non-zero norm, then unit L2-normalize."""
    if len(values) != expected_dimensions:
        raise EmbeddingGenerationError(
            f"Expected {expected_dimensions} embedding dimensions, got {len(values)}"
        )
    if any(not math.isfinite(value) for value in values):
        raise EmbeddingGenerationError("Embedding vector contains non-finite values")
    norm = math.sqrt(sum(value * value for value in values))
    if norm <= 0.0:
        raise EmbeddingGenerationError("Embedding vector has zero norm")
    return [value / norm for value in values]


class GeminiEmbeddingProvider(EmbeddingProvider):
    """Adapter wrapping google-genai async embed_content with timeout and L2 normalization."""

    def __init__(self, api_key: str, config: GeminiEmbeddingConfig | None = None):
        resolved = config or GeminiEmbeddingConfig()
        self._model_name = resolved.model_name
        self._dimensions = resolved.output_dimensions
        self._timeout_seconds = resolved.timeout_seconds
        self._client = genai.Client(api_key=api_key) if api_key else None

    async def embed(self, text: str, task_type: str) -> list[float]:
        if self._client is None:
            raise EmbeddingGenerationError("GEMINI_API_KEY is not configured")
        raw_values = await self._request_values(text, task_type)
        return normalize_embedding(raw_values, self._dimensions)

    async def _request_values(self, text: str, task_type: str) -> list[float]:
        try:
            response = await self._invoke_gemini(text, task_type)
        except genai_errors.APIError as exc:
            raise EmbeddingGenerationError(
                f"Gemini embedding API error ({exc.code}): {exc.message}"
            ) from exc
        except (httpx.HTTPError, TimeoutError, OSError, ValueError) as exc:
            raise EmbeddingGenerationError(
                f"Gemini embedding transport/response failure: {type(exc).__name__}"
            ) from exc
        return _extract_values(response)

    async def _invoke_gemini(self, text: str, task_type: str):
        return await asyncio.wait_for(
            self._client.aio.models.embed_content(
                model=self._model_name,
                contents=text,
                config=self._build_config(task_type),
            ),
            timeout=self._timeout_seconds,
        )

    def _build_config(self, task_type: str) -> types.EmbedContentConfig:
        return types.EmbedContentConfig(
            task_type=task_type,
            output_dimensionality=self._dimensions,
        )

    def model_version(self) -> str:
        return self._model_name

    def dimensions(self) -> int:
        return self._dimensions

    async def aclose(self) -> None:
        if self._client is not None:
            await self._client.aio.aclose()


def _extract_values(response) -> list[float]:
    embeddings = getattr(response, "embeddings", None)
    if not embeddings or not embeddings[0].values:
        raise EmbeddingGenerationError("Gemini returned empty embedding response")
    return list(embeddings[0].values)
