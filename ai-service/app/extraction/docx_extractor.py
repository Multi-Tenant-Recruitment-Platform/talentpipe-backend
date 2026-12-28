import io

import docx

from app.exceptions import ExtractionError
from app.extraction.docx_collector import DocxXmlCollector
from app.extraction.docx_security import DocxArchiveValidator
from app.extraction.extractor import DocumentExtractor
from app.extraction.limits import ExtractionLimits
from app.extraction.text_normalizer import (
    EXTRACTOR_VERSION,
    MIN_READABLE_CHARS,
    CvTextNormalizer,
)
from app.models.extraction_response import ExtractionResponse


class DocxExtractor(DocumentExtractor):
    """Extracts headers, footers, body, SDTs, text boxes, and nested tables from .docx resumes."""

    def __init__(
        self,
        normalizer: CvTextNormalizer,
        max_uncompressed_bytes: int = 25 * 1024 * 1024,
        limits: ExtractionLimits | None = None,
        *,
        archive_validator: DocxArchiveValidator | None = None,
        collector: DocxXmlCollector | None = None,
    ):
        self._normalizer = normalizer
        self._limits = limits or ExtractionLimits(
            max_docx_uncompressed_bytes=max_uncompressed_bytes
        )
        self._archive_validator = archive_validator or DocxArchiveValidator(limits=self._limits)
        self._collector = collector or DocxXmlCollector()

    def extract(self, data: bytes) -> ExtractionResponse:
        self._archive_validator.validate(data)
        try:
            document = docx.Document(io.BytesIO(data))
        except Exception as exc:
            raise ExtractionError("Failed to parse DOCX document") from exc

        segments = self._collector.collect(document)
        cleaned = self._normalizer.normalize("\n".join(segments))[: self._limits.max_output_chars]
        char_count = len(cleaned)
        page_count, is_estimated = self._collector.read_page_count(data, len(document.sections))
        warnings = ["DOCX_PAGE_COUNT_ESTIMATED"] if is_estimated else []
        return ExtractionResponse(
            extracted_text=cleaned,
            char_count=char_count,
            page_count=page_count,
            format="DOCX",
            extractor="python-docx",
            empty_or_scanned=char_count < MIN_READABLE_CHARS,
            extractor_version=EXTRACTOR_VERSION,
            quality_warnings=warnings,
        )
