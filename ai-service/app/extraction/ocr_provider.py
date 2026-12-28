import datetime
import logging
import threading
from dataclasses import dataclass
from typing import Protocol

from google import genai
from google.genai import errors as genai_errors
from google.genai import types

from app.exceptions import TransientExtractionError

logger = logging.getLogger(__name__)

_OCR_TRANSCRIPTION_PROMPT = (
    "Transcribe all readable text from this resume/CV page accurately in logical reading order. "
    "Preserve line breaks between headings, bullets, dates, and entries. "
    "Output only the transcribed text with no commentary, markdown fences, or image descriptions."
)
_RETRYABLE_STATUS_CODES = frozenset({429, 500, 502, 503, 504})
_PERMANENT_STATUS_CODES = frozenset({400, 401, 403, 404})


@dataclass(frozen=True)
class OcrPageResult:
    """Transcribed page text plus safe token telemetry (never contains PII metadata)."""

    text: str
    input_tokens: int = 0
    output_tokens: int = 0
    truncated: bool = False


class OcrProvider(Protocol):
    """Narrow ISP port isolating OCR/vision vendors from PDF extraction orchestration."""

    def name(self) -> str:
        """Short identifier for extractor telemetry (e.g. 'gemini-vision', 'noop')."""

    def is_available(self) -> bool:
        """Return True when the provider is enabled and ready to process a page."""

    def extract_page(
        self,
        page_image: bytes,
        mime_type: str,
        page_index: int,
        timeout_seconds: float | None = None,
    ) -> OcrPageResult:
        """Extract plain text from one rendered page image."""


class DailyOcrBudget:
    """Thread-safe UTC daily page quota guard (per-process; use Redis for multi-replica caps)."""

    def __init__(self, max_pages_per_day: int):
        self._max_pages_per_day = max(max_pages_per_day, 0)
        self._lock = threading.Lock()
        self._current_day = self._utc_today()
        self._used = 0

    @staticmethod
    def _utc_today() -> datetime.date:
        return datetime.datetime.now(datetime.UTC).date()

    def try_consume(self) -> bool:
        """Reserve one OCR page slot for today (UTC); return False if budget is exhausted."""
        with self._lock:
            today = self._utc_today()
            if today != self._current_day:
                self._current_day = today
                self._used = 0
            if self._used >= self._max_pages_per_day:
                return False
            self._used += 1
            return True

    def remaining(self) -> int:
        with self._lock:
            if self._utc_today() != self._current_day:
                return self._max_pages_per_day
            return max(self._max_pages_per_day - self._used, 0)


class NoOpOcrProvider:
    """Default safe OCR implementation performing zero external calls and zero PII egress."""

    def name(self) -> str:
        return "noop"

    def is_available(self) -> bool:
        return False

    def extract_page(
        self,
        page_image: bytes,
        mime_type: str,
        page_index: int,
        timeout_seconds: float | None = None,
    ) -> OcrPageResult:
        _ = (page_image, mime_type, page_index, timeout_seconds)
        return OcrPageResult(text="")


class GeminiVisionOcrAdapter:
    """Cost-bounded Adapter wrapping google-genai multimodal OCR for failing PDF pages only.

    Cost and reliability guardrails:
    - Opt-in via OCR_ENABLED=false by default.
    - Uses configurable Flash/Flash-Lite tier model at temperature=0.0.
    - Caps per-request HTTP timeout to the caller's remaining extraction deadline.
    - Raises TransientExtractionError for retryable errors (429/5xx/network/budget exhausted)
      so the backend keeps the CV PENDING; logs permanent config/auth errors (400/401/403/404)
      and falls back cleanly instead of retrying forever.
    - Detects MAX_TOKENS truncation and logs counters only (never CV text or page bytes).
    """

    def __init__(
        self,
        *,
        api_key: str,
        model_name: str = "gemini-2.5-flash-lite",
        max_output_tokens: int = 2500,
        timeout_seconds: float = 12.0,
        daily_budget: DailyOcrBudget | None = None,
        client: genai.Client | None = None,
    ):
        self._model_name = model_name
        self._max_output_tokens = max_output_tokens
        self._timeout_seconds = timeout_seconds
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

    def extract_page(
        self,
        page_image: bytes,
        mime_type: str,
        page_index: int,
        timeout_seconds: float | None = None,
    ) -> OcrPageResult:
        if self._client is None:
            raise TransientExtractionError("OCR provider is not configured")
        effective_timeout = self._effective_timeout(timeout_seconds)
        if not self._daily_budget.try_consume():
            logger.warning("Daily OCR page budget exhausted; deferring page %d", page_index)
            raise TransientExtractionError("Daily OCR page budget exhausted")

        config = types.GenerateContentConfig(
            temperature=0.0,
            max_output_tokens=self._max_output_tokens,
            http_options=types.HttpOptions(timeout=int(effective_timeout * 1000)),
        )
        response = self._call_gemini(page_image, mime_type, page_index, config)
        if response is None:
            return OcrPageResult(text="")
        return self._parse_response(response, page_index)

    def _effective_timeout(self, remaining_seconds: float | None) -> float:
        if remaining_seconds is None:
            return max(self._timeout_seconds, 1.0)
        if remaining_seconds <= 0.0:
            raise TransientExtractionError("Document extraction exceeded time limit")
        return max(min(self._timeout_seconds, remaining_seconds), 0.5)

    def _call_gemini(
        self,
        page_image: bytes,
        mime_type: str,
        page_index: int,
        config: types.GenerateContentConfig,
    ):
        try:
            return self._client.models.generate_content(
                model=self._model_name,
                contents=[
                    types.Part.from_bytes(data=page_image, mime_type=mime_type),
                    _OCR_TRANSCRIPTION_PROMPT,
                ],
                config=config,
            )
        except genai_errors.APIError as exc:
            status_code = getattr(exc, "code", None)
            if status_code in _PERMANENT_STATUS_CODES:
                logger.error(
                    "Permanent Gemini Vision OCR error on page %d (status=%s); skipping OCR",
                    page_index,
                    status_code,
                )
                return None
            if status_code in _RETRYABLE_STATUS_CODES or status_code is None:
                logger.warning(
                    "Retryable Gemini Vision OCR error on page %d (status=%s)",
                    page_index,
                    status_code,
                )
                raise TransientExtractionError("OCR service temporarily unavailable") from exc
            logger.error(
                "Unexpected Gemini Vision OCR API status %s on page %d; skipping OCR",
                status_code,
                page_index,
            )
            return None
        except Exception as exc:
            logger.warning(
                "Gemini Vision OCR failed on page %d (%s); deferring for retry",
                page_index,
                type(exc).__name__,
            )
            raise TransientExtractionError("OCR service temporarily unavailable") from exc

    def _parse_response(self, response, page_index: int) -> OcrPageResult:
        text = (getattr(response, "text", None) or "").strip()
        usage = getattr(response, "usage_metadata", None)
        input_tokens = int(getattr(usage, "prompt_token_count", 0) or 0)
        output_tokens = int(getattr(usage, "candidates_token_count", 0) or 0)
        truncated = self._is_truncated(response)
        if truncated:
            logger.warning(
                "Gemini Vision OCR output hit max_output_tokens on page %d (chars=%d)",
                page_index,
                len(text),
            )
        logger.info(
            "OCR fallback completed page=%d model=%s input_tokens=%d output_tokens=%d chars=%d",
            page_index,
            self._model_name,
            input_tokens,
            output_tokens,
            len(text),
        )
        return OcrPageResult(
            text=text,
            input_tokens=input_tokens,
            output_tokens=output_tokens,
            truncated=truncated,
        )

    @staticmethod
    def _is_truncated(response) -> bool:
        candidates = getattr(response, "candidates", None) or ()
        if not candidates:
            return False
        finish_reason = str(getattr(candidates[0], "finish_reason", "") or "")
        return "MAX_TOKENS" in finish_reason.upper()
