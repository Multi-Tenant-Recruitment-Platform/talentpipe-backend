from functools import lru_cache

from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """Environment configuration, lazy-loaded so tests do not require secrets at import."""

    model_config = SettingsConfigDict(env_file=".env", env_file_encoding="utf-8", extra="ignore")

    gemini_api_key: str = ""
    gemini_embedding_model_name: str = "gemini-embedding-001"
    gemini_embedding_dimensions: int = Field(default=768, gt=0, le=2000)
    max_embedding_input_chars: int = Field(default=8_000, gt=0)
    embedding_cache_max_size: int = Field(default=512, ge=0)
    embedding_timeout_seconds: float = Field(default=8.0, gt=0.0)
    llm_timeout_seconds: float = Field(default=25.0, gt=0.0)
    max_cv_upload_bytes: int = Field(default=5 * 1024 * 1024, gt=0)
    max_docx_uncompressed_bytes: int = Field(default=25 * 1024 * 1024, gt=0)
    log_level: str = "INFO"


@lru_cache(maxsize=1)
def get_settings() -> Settings:
    """Return cached settings singleton created on first use."""
    return Settings()
