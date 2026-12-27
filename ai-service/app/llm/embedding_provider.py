from abc import ABC, abstractmethod


class EmbeddingProvider(ABC):
    """Port abstracting vector embedding generation from vendor SDKs (DIP)."""

    @abstractmethod
    async def embed(self, text: str, task_type: str) -> list[float]:
        """Generate a normalized embedding vector for prepared plain text."""

    @abstractmethod
    def model_version(self) -> str:
        """Return the model identifier persisted alongside each vector."""

    @abstractmethod
    def dimensions(self) -> int:
        """Return the fixed output vector dimensionality."""

    @abstractmethod
    async def aclose(self) -> None:
        """Release underlying HTTP/client resources cleanly on shutdown."""
