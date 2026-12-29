class ExtractionError(Exception):
    """Raised when binary document text extraction fails or detects an unsafe archive."""


class UnsupportedDocumentFormatError(ExtractionError):
    """Raised when uploaded file magic bytes are neither PDF nor DOCX."""


class EmbeddingGenerationError(Exception):
    """Raised when upstream embedding generation fails or returns an invalid vector."""


class NonRetryableEmbeddingError(EmbeddingGenerationError):
    """Raised for deterministic embedding failures (config, validation, 4xx) that must not retry."""
