from dataclasses import dataclass


@dataclass(frozen=True)
class ExtractionLimits:
    """Cohesive parameter object bounding document extraction time, size, and structure."""

    max_upload_bytes: int = 5 * 1024 * 1024
    max_pdf_pages: int = 30
    max_docx_entries: int = 200
    max_docx_uncompressed_bytes: int = 25 * 1024 * 1024
    max_docx_entry_bytes: int = 10 * 1024 * 1024
    max_docx_compression_ratio: int = 250
    max_output_chars: int = 200_000
    timeout_seconds: float = 15.0
