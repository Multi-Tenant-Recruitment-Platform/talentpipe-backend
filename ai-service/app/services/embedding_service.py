from dataclasses import dataclass
from typing import Protocol

from app.exceptions import EmbeddingGenerationError, InvalidEmbeddingInputError
from app.llm.embedding_provider import EmbeddingProvider
from app.models.embedding_request import EmbeddingRequest
from app.models.embedding_response import EmbeddingResponse
from app.safety.embedding_cache import EmbeddingCache, EmbeddingCacheKey
from app.safety.injection_guard import PromptInjectionGuard
from app.safety.pii_redactor import CvPiiRedactor

DEFAULT_MAX_INPUT_CHARS = 8_000


@dataclass(frozen=True)
class PreparedEmbeddingInput:
    """Sanitized, bounded text paired with its embedding task type."""

    text: str
    task_type: str


class EmbeddingPreparationStrategy(Protocol):
    """Strategy interface preparing one document kind for embedding."""

    def prepare(self, raw_text: str) -> PreparedEmbeddingInput:
        """Sanitize, bound, and tag text with the matching embedding task type."""


class CvPreparationStrategy:
    """Masks direct PII and prompt-injection markers before embedding CV text."""

    def __init__(
        self,
        pii_redactor: CvPiiRedactor,
        injection_guard: PromptInjectionGuard,
        max_chars: int = DEFAULT_MAX_INPUT_CHARS,
    ):
        self._pii_redactor = pii_redactor
        self._injection_guard = injection_guard
        self._max_chars = max_chars

    def prepare(self, raw_text: str) -> PreparedEmbeddingInput:
        redacted = self._pii_redactor.redact(raw_text, blind_mode=True)
        sanitized = self._injection_guard.sanitize_cv(redacted)
        return PreparedEmbeddingInput(
            text=_normalize_and_bound(sanitized, self._max_chars),
            task_type="SEMANTIC_SIMILARITY",
        )


class JobPreparationStrategy:
    """Masks contact PII, sanitizes delimiter tags, and bounds job specification text."""

    def __init__(
        self,
        pii_redactor: CvPiiRedactor,
        injection_guard: PromptInjectionGuard,
        max_chars: int = DEFAULT_MAX_INPUT_CHARS,
    ):
        self._pii_redactor = pii_redactor
        self._injection_guard = injection_guard
        self._max_chars = max_chars

    def prepare(self, raw_text: str) -> PreparedEmbeddingInput:
        redacted = self._pii_redactor.redact_job_contacts(raw_text)
        sanitized = self._injection_guard.sanitize_job_description(redacted)
        return PreparedEmbeddingInput(
            text=_normalize_and_bound(sanitized, self._max_chars),
            task_type="SEMANTIC_SIMILARITY",
        )


class EmbeddingPreparationRegistry:
    """Dispatches embedding text preparation by document kind without conditionals."""

    def __init__(self, strategies: dict[str, EmbeddingPreparationStrategy]):
        self._strategies = dict(strategies)

    def prepare(self, kind: str, raw_text: str) -> PreparedEmbeddingInput:
        strategy = self._strategies.get(kind)
        if strategy is None:
            raise EmbeddingGenerationError(f"Unsupported embedding kind: {kind}")
        return strategy.prepare(raw_text)


class EmbeddingService:
    """Facade orchestrating sanitization, in-memory caching, and vector generation."""

    def __init__(
        self,
        provider: EmbeddingProvider,
        preparation_registry: EmbeddingPreparationRegistry,
        cache: EmbeddingCache | None = None,
    ):
        self._provider = provider
        self._registry = preparation_registry
        self._cache = cache

    async def generate(self, request: EmbeddingRequest) -> EmbeddingResponse:
        prepared = self._prepare_input(request)
        vector = await self._resolve_vector(request.kind, prepared)
        return EmbeddingResponse(
            embedding=vector,
            model_version=self._provider.model_version(),
            dimensions=self._provider.dimensions(),
        )

    def _prepare_input(self, request: EmbeddingRequest) -> PreparedEmbeddingInput:
        prepared = self._registry.prepare(request.kind, request.text)
        if not prepared.text:
            raise InvalidEmbeddingInputError("Text is empty after sanitization")
        return prepared

    async def _resolve_vector(self, kind: str, prepared: PreparedEmbeddingInput) -> list[float]:
        cache_key = EmbeddingCacheKey(
            kind=kind,
            model_version=self._provider.model_version(),
            task_type=prepared.task_type,
            prepared_text=prepared.text,
        )
        cached = self._cache.get(cache_key) if self._cache is not None else None
        if cached is not None:
            return cached
        vector = await self._provider.embed(prepared.text, prepared.task_type)
        if self._cache is not None:
            self._cache.put(cache_key, vector)
        return vector

    async def aclose(self) -> None:
        await self._provider.aclose()


def _normalize_and_bound(text: str, max_chars: int) -> str:
    cleaned = text.replace("\x00", "").strip()
    return cleaned[:max_chars].strip()
