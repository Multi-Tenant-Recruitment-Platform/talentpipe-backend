class ExtractionError(Exception):
    """Raised when binary document text extraction fails or detects an unsafe archive."""


class TransientExtractionError(Exception):
    """Raised on temporary OCR/timeout failures so callers keep the CV PENDING for retry."""


class UnsupportedDocumentFormatError(ExtractionError):
    """Raised when uploaded file magic bytes are neither PDF nor DOCX."""


class EmbeddingGenerationError(Exception):
    """Raised when upstream embedding generation fails or returns an invalid vector."""


class InvalidEmbeddingInputError(Exception):
    """Raised when embedding text is empty or invalid after sanitization."""


class DetailsExtractionError(Exception):
    """Raised when structured CV field parsing fails or returns an invalid payload."""
