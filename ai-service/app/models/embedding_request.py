from typing import Literal

from pydantic import BaseModel, Field


class EmbeddingRequest(BaseModel):
    """Embedding request payload sent by the Spring Boot backend."""

    text: str = Field(..., min_length=1, max_length=50_000)
    kind: Literal["cv", "job"]
