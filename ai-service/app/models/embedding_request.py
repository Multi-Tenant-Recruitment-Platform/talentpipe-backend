from typing import Literal

from pydantic import BaseModel, Field, field_validator


class EmbeddingRequest(BaseModel):
    """Embedding request payload sent by the Spring Boot backend."""

    text: str = Field(..., min_length=1, max_length=50_000)
    kind: Literal["cv", "job"]

    @field_validator("text")
    @classmethod
    def require_non_blank_text(cls, value: str) -> str:
        """Reject whitespace-only or null-byte-only input with HTTP 422."""
        if not value.replace("\x00", "").strip():
            raise ValueError("text must not be empty or whitespace only")
        return value
