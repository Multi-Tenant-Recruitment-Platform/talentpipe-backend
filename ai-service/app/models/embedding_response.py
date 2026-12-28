from pydantic import BaseModel, Field


class EmbeddingResponse(BaseModel):
    """Normalized embedding vector returned to the Spring Boot backend."""

    embedding: list[float] = Field(..., min_length=1)
    model_version: str = Field(..., min_length=1)
    dimensions: int = Field(..., gt=0)
