from dataclasses import dataclass
from typing import Protocol

from app.exceptions import NonRetryableEmbeddingError
from app.llm.embedding_provider import EmbeddingProvider
from app.models.embedding_request import EmbeddingRequest
from app.models.embedding_response import EmbeddingResponse
from app.safety.injection_guard import PromptInjectionGuard
from app.safety.pii_redactor import CvPiiRedactor
from app.safety.text_pipeline import normalize_for_safety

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
    """Normalizes, masks direct PII, and filters injection markers before embedding CV text."""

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
        # Pipeline order is security-critical: normalize FIRST so embedded invisible chars
        # cannot split PII tokens past redaction and get stripped afterwards.
        normalized = _bound_text(normalize_for_safety(raw_text), self._max_chars)
        redacted = self._pii_redactor.redact(normalized, blind_mode=True)
        sanitized = self._injection_guard.sanitize_cv(redacted)
        return PreparedEmbeddingInput(
            text=_bound_text(sanitized, self._max_chars),
            task_type="SEMANTIC_SIMILARITY",
        )


class JobPreparationStrategy:
    """Normalizes, strips delimiter tags, and bounds job text before embedding."""

    def __init__(
        self,
        injection_guard: PromptInjectionGuard,
        max_chars: int = DEFAULT_MAX_INPUT_CHARS,
    ):
        self._injection_guard = injection_guard
        self._max_chars = max_chars

    def prepare(self, raw_text: str) -> PreparedEmbeddingInput:
        normalized = _bound_text(normalize_for_safety(raw_text), self._max_chars)
        sanitized = self._injection_guard.sanitize_job_description(normalized)
        return PreparedEmbeddingInput(
            text=_bound_text(sanitized, self._max_chars),
            task_type="SEMANTIC_SIMILARITY",
        )


class EmbeddingPreparationRegistry:
    """Dispatches embedding text preparation by document kind without conditionals."""

    def __init__(self, strategies: dict[str, EmbeddingPreparationStrategy]):
        self._strategies = dict(strategies)

    def prepare(self, kind: str, raw_text: str) -> PreparedEmbeddingInput:
        strategy = self._strategies.get(kind)
        if strategy is None:
            raise NonRetryableEmbeddingError(f"Unsupported embedding kind: {kind}")
        return strategy.prepare(raw_text)


class EmbeddingService:
    """Facade orchestrating preparation strategies and vector generation."""

    def __init__(
        self,
        provider: EmbeddingProvider,
        preparation_registry: EmbeddingPreparationRegistry,
    ):
        self._provider = provider
        self._registry = preparation_registry

    async def generate(self, request: EmbeddingRequest) -> EmbeddingResponse:
        prepared = self._registry.prepare(request.kind, request.text)
        if not prepared.text:
            raise NonRetryableEmbeddingError("Text is empty after sanitization")
        vector = await self._provider.embed(prepared.text, prepared.task_type)
        return EmbeddingResponse(
            embedding=vector,
            model_version=self._provider.model_version(),
            dimensions=self._provider.dimensions(),
        )

    async def aclose(self) -> None:
        await self._provider.aclose()


def _bound_text(text: str, max_chars: int) -> str:
    return text.replace("\x00", "").strip()[:max_chars].strip()
