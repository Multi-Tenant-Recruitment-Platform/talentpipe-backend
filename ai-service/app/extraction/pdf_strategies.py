import logging
import threading
import time
from typing import Protocol

import pymupdf
import pymupdf4llm

from app.exceptions import TransientExtractionError
from app.extraction.ocr_provider import NoOpOcrProvider, OcrProvider

logger = logging.getLogger(__name__)


class PdfPageExtractionStrategy(Protocol):
    """Strategy interface extracting text for a single PDF page index."""

    def name(self) -> str:
        """Short strategy identifier for extractor provenance."""

    def extract_page(self, doc, page_index: int) -> str:
        """Return extracted text for the given 0-based page index."""


class PyMuPdf4LlmPageStrategy:
    """Primary layout-aware strategy preserving Canva/LaTeX multi-column reading order."""

    def name(self) -> str:
        return "pymupdf4llm"

    def extract_page(self, doc, page_index: int) -> str:
        try:
            return pymupdf4llm.to_markdown(doc, pages=[page_index]) or ""
        except Exception as exc:
            logger.warning(
                "pymupdf4llm failed on page %d (%s)", page_index, type(exc).__name__
            )
            return ""


class PyMuPdfBlocksPageStrategy:
    """Native fallback sorting text blocks by reading position when layout markdown degrades."""

    def name(self) -> str:
        return "pymupdf-blocks"

    def extract_page(self, doc, page_index: int) -> str:
        try:
            page = doc[page_index]
            blocks = page.get_text("blocks", sort=True)
            lines = [block[4].strip() for block in blocks if len(block) > 4 and block[6] == 0]
            return "\n".join(line for line in lines if line)
        except Exception as exc:
            logger.warning(
                "pymupdf-blocks failed on page %d (%s)", page_index, type(exc).__name__
            )
            return ""


class OcrPageStrategy:
    """Last-resort cost-bounded OCR strategy rendering grayscale JPEG images for failing pages."""

    def __init__(
        self,
        ocr_provider: OcrProvider | None = None,
        *,
        dpi: int = 180,
        max_dimension_px: int = 1536,
        max_pages_per_doc: int = 5,
        jpeg_quality: int = 80,
    ):
        self._provider = ocr_provider or NoOpOcrProvider()
        self._dpi = dpi
        self._max_dimension_px = max_dimension_px
        self._max_pages_per_doc = max(max_pages_per_doc, 0)
        self._jpeg_quality = jpeg_quality
        self._local = threading.local()

    def reset_document_counter(self, deadline: float | None = None) -> None:
        """Reset thread-local per-document OCR page limit and deadline for a new PDF."""
        self._local.pages_used = 0
        self._local.deadline = deadline

    def _get_pages_used(self) -> int:
        return int(getattr(self._local, "pages_used", 0))

    def _remaining_seconds(self) -> float | None:
        deadline = getattr(self._local, "deadline", None)
        if deadline is None:
            return None
        return deadline - time.monotonic()

    def name(self) -> str:
        return f"ocr({self._provider.name()})"

    def is_available(self) -> bool:
        return self._provider.is_available() and self._get_pages_used() < self._max_pages_per_doc

    def extract_page(self, doc, page_index: int) -> str:
        if not self.is_available():
            return ""
        remaining = self._remaining_seconds()
        if remaining is not None and remaining <= 0.0:
            raise TransientExtractionError("Document extraction exceeded time limit")
        self._local.pages_used = self._get_pages_used() + 1
        image_bytes, mime_type = self._render_bounded_grayscale(doc[page_index])
        result = self._provider.extract_page(
            image_bytes, mime_type, page_index, timeout_seconds=remaining
        )
        return result.text

    def _render_bounded_grayscale(self, page) -> tuple[bytes, str]:
        """Render page as bounded grayscale JPEG to minimize multimodal image tokens and cost."""
        zoom = self._compute_bounded_zoom(page)
        matrix = pymupdf.Matrix(zoom, zoom)
        pixmap = page.get_pixmap(matrix=matrix, colorspace=pymupdf.csGRAY, alpha=False)
        return pixmap.tobytes("jpeg", jpg_quality=self._jpeg_quality), "image/jpeg"

    def _compute_bounded_zoom(self, page) -> float:
        base_zoom = self._dpi / 72.0
        longest_side = max(float(page.rect.width), float(page.rect.height), 1.0)
        cap_zoom = self._max_dimension_px / longest_side
        return max(min(base_zoom, cap_zoom), 0.5)
