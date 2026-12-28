import time
from collections.abc import Sequence

import pymupdf

from app.exceptions import ExtractionError, TransientExtractionError
from app.extraction.extractor import DocumentExtractor
from app.extraction.limits import ExtractionLimits
from app.extraction.pdf_quality import (
    PageQualityEvaluator,
    PageQualityVerdict,
    compute_image_coverage_ratio,
    is_page_visually_blank,
)
from app.extraction.pdf_strategies import (
    OcrPageStrategy,
    PdfPageExtractionStrategy,
    PyMuPdf4LlmPageStrategy,
    PyMuPdfBlocksPageStrategy,
)
from app.extraction.text_normalizer import (
    EXTRACTOR_VERSION,
    MIN_READABLE_CHARS,
    CvTextNormalizer,
)
from app.models.extraction_response import ExtractionResponse

_SEVERE_DEGRADATION_WARNINGS = frozenset(
    {"HYBRID_IMAGE_HEAVY", "BROKEN_CMAP_CID", "REPLACEMENT_CHARS"}
)


class PdfLayoutExtractor(DocumentExtractor):
    """Per-page quality-gated PDF extractor chaining layout, native blocks, and optional OCR."""

    def __init__(
        self,
        normalizer: CvTextNormalizer,
        limits: ExtractionLimits | None = None,
        *,
        strategies: Sequence[PdfPageExtractionStrategy] | None = None,
        quality_evaluator: PageQualityEvaluator | None = None,
    ):
        self._normalizer = normalizer
        self._limits = limits or ExtractionLimits()
        self._strategies: tuple[PdfPageExtractionStrategy, ...] = (
            tuple(strategies)
            if strategies is not None
            else (PyMuPdf4LlmPageStrategy(), PyMuPdfBlocksPageStrategy())
        )
        self._quality_evaluator = quality_evaluator or PageQualityEvaluator()

    def extract(self, data: bytes) -> ExtractionResponse:
        page_count, page_texts, used_extractors, degraded_pages, warnings = self._read_pdf(data)
        joined = "\n\n".join(text for text in page_texts if text.strip())
        cleaned = self._normalizer.normalize(joined)[: self._limits.max_output_chars]
        char_count = len(cleaned)
        empty_or_scanned = char_count < MIN_READABLE_CHARS or self._is_unrecovered_degraded(
            page_count, degraded_pages, char_count, warnings
        )
        return ExtractionResponse(
            extracted_text=cleaned,
            char_count=char_count,
            page_count=page_count,
            format="PDF",
            extractor="+".join(used_extractors) if used_extractors else "pymupdf4llm",
            empty_or_scanned=empty_or_scanned,
            extractor_version=EXTRACTOR_VERSION,
            quality_warnings=sorted(warnings),
            degraded_pages=degraded_pages,
        )

    def _read_pdf(self, data: bytes) -> tuple[int, list[str], list[str], list[int], set[str]]:
        deadline = time.monotonic() + self._limits.timeout_seconds
        self._reset_document_strategies(deadline)
        try:
            with pymupdf.open(stream=data, filetype="pdf") as doc:
                if doc.is_encrypted or doc.needs_pass:
                    raise ExtractionError("Encrypted PDF documents are not supported")
                page_count = len(doc)
                if page_count > self._limits.max_pdf_pages:
                    raise ExtractionError("PDF page count exceeds allowed limit")
                return self._extract_all_pages(doc, page_count, deadline)
        except (ExtractionError, TransientExtractionError):
            raise
        except Exception as exc:
            raise ExtractionError("Failed to parse PDF document") from exc

    def _extract_all_pages(
        self, doc, page_count: int, deadline: float
    ) -> tuple[int, list[str], list[str], list[int], set[str]]:
        page_texts: list[str] = []
        used_extractors: list[str] = []
        degraded_pages: list[int] = []
        warnings: set[str] = set()

        for page_index in range(page_count):
            self._check_deadline(deadline)
            text, strategy_name, verdict = self._extract_page_with_fallback(
                doc, page_index, deadline
            )
            page_texts.append(text)
            if strategy_name and strategy_name not in used_extractors:
                used_extractors.append(strategy_name)
            if not verdict.passed:
                degraded_pages.append(page_index + 1)
                warnings.update(verdict.reasons)

        return page_count, page_texts, used_extractors, degraded_pages, warnings

    def _extract_page_with_fallback(
        self, doc, page_index: int, deadline: float
    ) -> tuple[str, str, PageQualityVerdict]:
        page = doc[page_index]
        image_ratio = compute_image_coverage_ratio(page)
        blank = is_page_visually_blank(page)

        best_text = ""
        best_strategy = self._strategies[0].name() if self._strategies else ""
        best_verdict = self._quality_evaluator.evaluate(
            page_index=page_index,
            text="",
            image_coverage_ratio=image_ratio,
            is_visually_blank=blank,
        )
        if blank:
            return "", best_strategy, best_verdict

        for idx, strategy in enumerate(self._strategies):
            self._check_deadline(deadline)
            raw_text = strategy.extract_page(doc, page_index)
            normalized = self._normalizer.normalize(raw_text)
            verdict = self._quality_evaluator.evaluate(
                page_index=page_index,
                text=normalized,
                image_coverage_ratio=image_ratio,
                is_visually_blank=False,
            )
            if idx == 0 or self._is_better_candidate(verdict, best_verdict):
                best_text, best_strategy, best_verdict = normalized, strategy.name(), verdict
            if verdict.passed:
                return best_text, best_strategy, best_verdict

        return best_text, best_strategy, best_verdict

    @staticmethod
    def _check_deadline(deadline: float) -> None:
        if time.monotonic() >= deadline:
            raise TransientExtractionError("Document extraction exceeded time limit")

    def _reset_document_strategies(self, deadline: float) -> None:
        for strategy in self._strategies:
            if isinstance(strategy, OcrPageStrategy):
                strategy.reset_document_counter(deadline=deadline)

    @staticmethod
    def _is_better_candidate(
        candidate: PageQualityVerdict, current: PageQualityVerdict
    ) -> bool:
        if candidate.passed and not current.passed:
            return True
        if current.passed and not candidate.passed:
            return False
        return candidate.quality_score() > current.quality_score()

    @staticmethod
    def _is_unrecovered_degraded(
        page_count: int,
        degraded_pages: list[int],
        char_count: int,
        warnings: set[str],
    ) -> bool:
        if page_count <= 0 or len(degraded_pages) != page_count:
            return False
        if char_count < 150:
            return True
        return bool(warnings.intersection(_SEVERE_DEGRADATION_WARNINGS)) and char_count < 300
