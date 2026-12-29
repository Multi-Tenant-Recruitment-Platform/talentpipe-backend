from typing import Literal

from pydantic import BaseModel, ConfigDict, Field


class EmbeddingRequest(BaseModel):
    """Embedding request payload sent by the Spring Boot backend."""

    model_config = ConfigDict(extra="forbid")

    text: str = Field(..., min_length=1, max_length=50_000)
    kind: Literal["cv", "job"]
