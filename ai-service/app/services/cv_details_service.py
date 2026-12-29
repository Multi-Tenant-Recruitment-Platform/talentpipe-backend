from app.llm.cv_details_provider import CvDetailsProvider
from app.models.cv_details_response import CvDetailsResponse
from app.models.extraction_response import ExtractionResponse
from app.safety.injection_guard import PromptInjectionGuard

DEFAULT_MAX_DETAILS_INPUT_CHARS = 24_000


class CvDetailsService:
    """Orchestrates injection sanitization, input bounds, and structured CV parsing."""

    def __init__(
        self,
        provider: CvDetailsProvider,
        injection_guard: PromptInjectionGuard,
        max_input_chars: int = DEFAULT_MAX_DETAILS_INPUT_CHARS,
    ):
        self._provider = provider
        self._injection_guard = injection_guard
        self._max_input_chars = max_input_chars

    async def extract_details(self, extraction: ExtractionResponse) -> CvDetailsResponse:
        if extraction.empty_or_scanned:
            return CvDetailsResponse.from_extraction(extraction)

        bounded = extraction.extracted_text[: self._max_input_chars].strip()
        sanitized = self._injection_guard.sanitize_cv(bounded).strip()
        if not sanitized:
            return CvDetailsResponse.from_extraction(extraction, empty_or_scanned=True)

        fields = await self._provider.extract_fields(sanitized)
        return CvDetailsResponse.from_extraction(
            extraction,
            fields=fields,
            model_version=self._provider.model_version(),
        )

    async def aclose(self) -> None:
        await self._provider.aclose()
