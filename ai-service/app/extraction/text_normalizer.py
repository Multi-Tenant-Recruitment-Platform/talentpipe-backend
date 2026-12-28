from collections.abc import Sequence

from app.extraction.normalization import NormalizationRule, default_normalization_rules

MIN_READABLE_CHARS = 50
EXTRACTOR_VERSION = "v2"


class CvTextNormalizer:
    """Runs an ordered composition of NormalizationRule strategies on extracted CV text."""

    def __init__(self, rules: Sequence[NormalizationRule] | None = None):
        self._rules: tuple[NormalizationRule, ...] = (
            tuple(rules) if rules is not None else default_normalization_rules()
        )

    def normalize(self, text: str) -> str:
        """Normalize ligatures, strip Markdown/invisible noise, and preserve logical lines."""
        result = text
        for rule in self._rules:
            result = rule.apply(result)
        return result
