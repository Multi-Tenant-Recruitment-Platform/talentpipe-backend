from functools import lru_cache
from typing import Literal

from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """Environment configuration, lazy-loaded so tests do not require secrets at import."""

    model_config = SettingsConfigDict(env_file=".env", env_file_encoding="utf-8", extra="ignore")

    gemini_api_key: str = ""
    gemini_embedding_model_name: str = "gemini-embedding-001"
    gemini_embedding_dimensions: int = Field(default=768, gt=0, le=2000)
    gemini_extraction_model_name: str = "gemini-2.5-flash"
    max_details_input_chars: int = Field(default=24_000, gt=0, le=100_000)
    max_embedding_input_chars: int = Field(default=8_000, gt=0, le=50_000)
    embedding_cache_max_size: int = Field(default=512, ge=0)
    embedding_timeout_seconds: float = Field(default=8.0, gt=0.0, le=120.0)
    llm_timeout_seconds: float = Field(default=25.0, gt=0.0, le=120.0)
    max_cv_upload_bytes: int = Field(default=5 * 1024 * 1024, gt=0, le=20 * 1024 * 1024)
    max_pdf_pages: int = Field(default=30, gt=0, le=100)
    max_docx_uncompressed_bytes: int = Field(default=25 * 1024 * 1024, gt=0, le=100 * 1024 * 1024)
    max_docx_entry_bytes: int = Field(default=10 * 1024 * 1024, gt=0, le=50 * 1024 * 1024)
    max_docx_entries: int = Field(default=200, gt=0, le=1_000)
    max_docx_compression_ratio: int = Field(default=250, gt=0, le=1_000)
    max_extraction_output_chars: int = Field(default=200_000, gt=0, le=1_000_000)
    extraction_timeout_seconds: float = Field(default=15.0, gt=0.0, le=60.0)
    # Opt-in cost-bounded Vision OCR fallback for scanned/hybrid/garbled PDF pages only.
    ocr_enabled: bool = False
    ocr_model_name: str = "gemini-2.5-flash-lite"
    ocr_max_pages_per_doc: int = Field(default=5, ge=0, le=30)
    ocr_daily_page_budget: int = Field(default=200, ge=0, le=50_000)
    ocr_dpi: int = Field(default=180, ge=72, le=300)
    ocr_max_dimension_px: int = Field(default=1536, ge=512, le=4096)
    ocr_max_output_tokens: int = Field(default=2500, ge=128, le=8192)
    ocr_timeout_seconds: float = Field(default=12.0, gt=0.0, le=60.0)
    log_level: Literal["DEBUG", "INFO", "WARNING", "ERROR", "CRITICAL"] = "INFO"


@lru_cache(maxsize=1)
def get_settings() -> Settings:
    """Return cached settings singleton created on first use."""
    return Settings()
