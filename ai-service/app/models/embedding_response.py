from pydantic import BaseModel, ConfigDict, Field


class EmbeddingResponse(BaseModel):
    """Normalized embedding vector returned to the Spring Boot backend."""

    model_config = ConfigDict(extra="forbid")

    embedding: list[float] = Field(..., min_length=1, max_length=2_000)
    model_version: str = Field(..., min_length=1, max_length=120)
    dimensions: int = Field(..., gt=0, le=2_000)
