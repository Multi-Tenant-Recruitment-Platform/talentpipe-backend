from abc import ABC, abstractmethod

from app.models.cv_details_response import ExtractedCvFields


class CvDetailsProvider(ABC):
    """Abstract port separating structured CV parsing from concrete LLM SDKs."""

    @abstractmethod
    async def extract_fields(self, sanitized_cv_text: str) -> ExtractedCvFields:
        """Extract separate structured fields from sanitized CV text."""

    @abstractmethod
    def model_version(self) -> str:
        """Identifier of the backing model."""

    @abstractmethod
    async def aclose(self) -> None:
        """Release any underlying HTTP/SDK resources."""
