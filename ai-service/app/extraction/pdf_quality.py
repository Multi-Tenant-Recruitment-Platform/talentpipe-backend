import re
from dataclasses import dataclass

_CID_TOKEN_RE = re.compile(r"\(cid:\d+\)")
_WORD_RE = re.compile(r"\S+")
_ALNUM_CHAR_RE = re.compile(r"[A-Za-z0-9]")
_MIN_IMAGE_AREA_FRACTION = 0.05  # ignore small headshots, logos, and QR codes


@dataclass(frozen=True)
class PageQualityMetrics:
    """Quantitative quality signals computed for one extracted PDF page."""

    page_index: int
    char_count: int
    image_coverage_ratio: float
    replacement_char_ratio: float
    cid_token_count: int
    alnum_word_ratio: float
    is_visually_blank: bool = False


@dataclass(frozen=True)
class PageQualityVerdict:
    """Quality-gate decision determining whether a page requires fallback extraction."""

    passed: bool
    reasons: tuple[str, ...]
    metrics: PageQualityMetrics

    def quality_score(self) -> float:
        """Monotonic heuristic score used to choose the best candidate among strategies."""
        if self.metrics.char_count == 0:
            return 0.0
        penalty = (self.metrics.cid_token_count * 15.0) + (
            self.metrics.replacement_char_ratio * 200.0
        )
        effective_chars = min(self.metrics.char_count, 5_000) * max(
            self.metrics.alnum_word_ratio, 0.1
        )
        return effective_chars - penalty


@dataclass(frozen=True)
class QualityThresholds:
    """Configurable thresholds for page quality evaluation."""

    min_page_chars: int = 40
    hybrid_image_coverage: float = 0.55
    hybrid_min_chars: int = 220
    max_cid_tokens: int = 2
    max_replacement_ratio: float = 0.02
    min_alnum_word_ratio: float = 0.55


class PageQualityEvaluator:
    """Evaluates extracted PDF page text to detect scans, hybrid Canva pages, and broken CMaps."""

    def __init__(self, thresholds: QualityThresholds | None = None):
        self._thresholds = thresholds or QualityThresholds()

    def evaluate(
        self,
        *,
        page_index: int,
        text: str,
        image_coverage_ratio: float,
        is_visually_blank: bool = False,
    ) -> PageQualityVerdict:
        """Compute quality metrics and return pass/fail reasons for fallback routing."""
        metrics = self._compute_metrics(
            page_index=page_index,
            text=text,
            image_coverage_ratio=image_coverage_ratio,
            is_visually_blank=is_visually_blank,
        )
        if metrics.is_visually_blank:
            return PageQualityVerdict(passed=True, reasons=(), metrics=metrics)

        reasons = self._collect_failure_reasons(metrics)
        return PageQualityVerdict(passed=not reasons, reasons=tuple(reasons), metrics=metrics)

    def _compute_metrics(
        self,
        *,
        page_index: int,
        text: str,
        image_coverage_ratio: float,
        is_visually_blank: bool,
    ) -> PageQualityMetrics:
        compact = text.strip()
        char_count = len(compact)
        cid_count = len(_CID_TOKEN_RE.findall(compact))
        replacement_ratio = (compact.count("\ufffd") / char_count) if char_count else 0.0
        alnum_word_ratio = self._compute_alnum_word_ratio(compact)
        return PageQualityMetrics(
            page_index=page_index,
            char_count=char_count,
            image_coverage_ratio=min(max(image_coverage_ratio, 0.0), 1.0),
            replacement_char_ratio=replacement_ratio,
            cid_token_count=cid_count,
            alnum_word_ratio=alnum_word_ratio,
            is_visually_blank=is_visually_blank,
        )

    def _collect_failure_reasons(self, metrics: PageQualityMetrics) -> list[str]:
        reasons: list[str] = []
        t = self._thresholds
        if metrics.char_count < t.min_page_chars:
            reasons.append("LOW_TEXT")
        if (
            metrics.image_coverage_ratio >= t.hybrid_image_coverage
            and metrics.char_count < t.hybrid_min_chars
        ):
            reasons.append("HYBRID_IMAGE_HEAVY")
        if metrics.cid_token_count >= t.max_cid_tokens:
            reasons.append("BROKEN_CMAP_CID")
        if metrics.replacement_char_ratio >= t.max_replacement_ratio:
            reasons.append("REPLACEMENT_CHARS")
        if (
            metrics.char_count >= t.min_page_chars
            and metrics.alnum_word_ratio < t.min_alnum_word_ratio
        ):
            reasons.append("LOW_ALNUM_RATIO")
        return reasons

    @staticmethod
    def _compute_alnum_word_ratio(text: str) -> float:
        words = _WORD_RE.findall(text)
        if not words:
            return 0.0
        valid_words = sum(1 for word in words if _ALNUM_CHAR_RE.search(word))
        return valid_words / len(words)


def compute_image_coverage_ratio(page) -> float:
    """Estimate fraction of page area covered by content-sized images (ignoring tiny icons)."""
    page_rect = page.rect
    page_area = float(page_rect.width * page_rect.height)
    if page_area <= 0.0:
        return 0.0

    covered = 0.0
    seen_bboxes: set[tuple[int, int, int, int]] = set()
    for image_info in page.get_image_info():
        bbox = image_info.get("bbox")
        if not bbox or len(bbox) != 4:
            continue
        rounded = (round(float(bbox[0])), round(float(bbox[1])),
                   round(float(bbox[2])), round(float(bbox[3])))
        if rounded in seen_bboxes:
            continue
        seen_bboxes.add(rounded)
        width = max(0.0, float(bbox[2]) - float(bbox[0]))
        height = max(0.0, float(bbox[3]) - float(bbox[1]))
        fraction = (width * height) / page_area
        if fraction >= _MIN_IMAGE_AREA_FRACTION:
            covered += fraction
    return min(covered, 1.0)


def is_page_visually_blank(page) -> bool:
    """Render a tiny grayscale thumbnail to skip blank trailing scanner pages before paid OCR."""
    import pymupdf

    pixmap = page.get_pixmap(dpi=24, colorspace=pymupdf.csGRAY, alpha=False)
    samples = pixmap.samples
    if not samples:
        return True
    dark_pixels = sum(1 for value in samples if value < 245)
    return (dark_pixels / len(samples)) < 0.002
