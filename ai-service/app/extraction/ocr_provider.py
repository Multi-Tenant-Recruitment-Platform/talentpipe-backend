import datetime
import logging
import threading
from dataclasses import dataclass
from typing import Protocol

from google import genai
from google.genai import types

from app.exceptions import TransientExtractionError

logger = logging.getLogger(__name__)

_OCR_TRANSCRIPTION_PROMPT = (
    "Transcribe all readable text from this resume/CV page accurately in logical reading order. "
    "Preserve line breaks between headings, bullets, dates, and entries. "
    "Output only the transcribed text with no commentary, markdown fences, or image descriptions."
)


@dataclass(frozen=True)
class OcrPageResult:
    """Transcribed page text plus safe token telemetry (never contains PII metadata)."""

    text: str
    input_tokens: int = 0
    output_tokens: int = 0


class OcrProvider(Protocol):
    """Narrow ISP port isolating OCR/vision vendors from PDF extraction orchestration."""

    def name(self) -> str:
        """Short identifier for extractor telemetry (e.g. 'gemini-vision', 'noop')."""

    def is_available(self) -> bool:
        """Return True when the provider is enabled and ready to process a page."""

    def extract_page(self, page_image: bytes, mime_type: str, page_index: int) -> OcrPageResult:
        """Extract plain text from one rendered page image."""


class DailyOcrBudget:
    """Thread-safe daily page quota guard preventing runaway OCR spend during traffic bursts."""

    def __init__(self, max_pages_per_day: int):
        self._max_pages_per_day = max(max_pages_per_day, 0)
        self._lock = threading.Lock()
        self._current_day = datetime.date.today()
        self._used = 0

    def try_consume(self) -> bool:
        """Reserve one OCR page slot for today; return False if the daily budget is exhausted."""
        with self._lock:
            today = datetime.date.today()
            if today != self._current_day:
                self._current_day = today
                self._used = 0
            if self._used >= self._max_pages_per_day:
                return False
            self._used += 1
            return True

    def remaining(self) -> int:
        with self._lock:
            today = datetime.date.today()
            if today != self._current_day:
                return self._max_pages_per_day
            return max(self._max_pages_per_day - self._used, 0)


class NoOpOcrProvider:
    """Default safe OCR implementation performing zero external calls and zero PII egress."""

    def name(self) -> str:
        return "noop"

    def is_available(self) -> bool:
        return False

    def extract_page(self, page_image: bytes, mime_type: str, page_index: int) -> OcrPageResult:
        _ = (page_image, mime_type, page_index)
        return OcrPageResult(text="")


class GeminiVisionOcrAdapter:
    """Cost-bounded Adapter wrapping google-genai multimodal OCR for failing PDF pages only.

    Cost and reliability guardrails:
    - Opt-in via OCR_ENABLED=false by default.
    - Uses configurable Flash/Flash-Lite tier model at temperature=0.0.
    - Tight max_output_tokens cap and commentary-free transcription prompt.
    - Raises TransientExtractionError on API errors or exhausted daily budget so the backend
      keeps the CV PENDING for retry instead of permanently marking it EMPTY_OR_SCANNED.
    - Logs counters only (never CV text or page bytes).
    """

    def __init__(
        self,
        *,
        api_key: str,
        model_name: str = "gemini-2.5-flash-lite",
        max_output_tokens: int = 1800,
        timeout_seconds: float = 12.0,
        daily_budget: DailyOcrBudget | None = None,
        client: genai.Client | None = None,
    ):
        self._model_name = model_name
        self._max_output_tokens = max_output_tokens
        self._daily_budget = daily_budget or DailyOcrBudget(max_pages_per_day=200)
        self._client = client
        if self._client is None and api_key:
            self._client = genai.Client(
                api_key=api_key,
                http_options=types.HttpOptions(timeout=int(timeout_seconds * 1000)),
            )

    def name(self) -> str:
        return f"gemini-vision:{self._model_name}"

    def is_available(self) -> bool:
        return self._client is not None

    def extract_page(self, page_image: bytes, mime_type: str, page_index: int) -> OcrPageResult:
        if self._client is None:
            raise TransientExtractionError("OCR provider is not configured")
        if not self._daily_budget.try_consume():
            logger.warning("Daily OCR page budget exhausted; deferring page %d", page_index)
            raise TransientExtractionError("Daily OCR page budget exhausted")

        try:
            response = self._client.models.generate_content(
                model=self._model_name,
                contents=[
                    types.Part.from_bytes(data=page_image, mime_type=mime_type),
                    _OCR_TRANSCRIPTION_PROMPT,
                ],
                config=types.GenerateContentConfig(
                    temperature=0.0,
                    max_output_tokens=self._max_output_tokens,
                ),
            )
        except Exception as exc:
            logger.warning(
                "Gemini Vision OCR failed on page %d (%s); deferring for retry",
                page_index,
                type(exc).__name__,
            )
            raise TransientExtractionError("OCR service temporarily unavailable") from exc

        text = (getattr(response, "text", None) or "").strip()
        usage = getattr(response, "usage_metadata", None)
        input_tokens = int(getattr(usage, "prompt_token_count", 0) or 0)
        output_tokens = int(getattr(usage, "candidates_token_count", 0) or 0)
        logger.info(
            "OCR fallback completed page=%d model=%s input_tokens=%d output_tokens=%d chars=%d",
            page_index,
            self._model_name,
            input_tokens,
            output_tokens,
            len(text),
        )
        return OcrPageResult(text=text, input_tokens=input_tokens, output_tokens=output_tokens)
