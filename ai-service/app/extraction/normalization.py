import re
import unicodedata
from typing import Protocol

_PUA_ICONS = re.compile(r"[\uE000-\uF8FF]")
_INVISIBLE_AND_SOFT_HYPHEN = re.compile(
    r"[\u00AD\u200B-\u200D\u202A-\u202E\u2060\u2066-\u2069\uFEFF]"
)
_MULTI_SPACES = re.compile(r"[^\S\n]+")
_MULTI_BLANK_LINES = re.compile(r"\n{3,}")

# ReDoS-safe Markdown cleanup patterns tailored for pymupdf4llm output.
_MD_HEADING_PREFIX = re.compile(r"(?m)^[ \t]{0,3}#{1,6}[ \t]+")
_MD_TABLE_DIVIDER = re.compile(
    r"(?m)^[ \t]*\|?(?:[ \t]*:?-{2,}:?[ \t]*\|)+[ \t]*:?-{2,}:?[ \t]*\|?[ \t]*(?:\n|$)"
)
_MD_LINK = re.compile(r"\[([^\[\]\n]{1,200})\]\(([^()\s]{1,500})\)")
_MD_BOLD_STARS = re.compile(r"\*\*([^*\n]+?)\*\*")
_MD_ITALIC_STARS = re.compile(r"(?<![\w*])\*([^\s*][^*\n]*?[^\s*]|[^\s*])\*(?![\w*])")
_MD_BOLD_UNDERSCORES = re.compile(r"(?<!\w)__([^_\n]+?)__(?!\w)")
_MD_BACKTICKS = re.compile(r"`([^`\n]+)`")

# Rejoin lowercase line-wrap hyphenations (e.g., "micro-\nservices" -> "microservices")
# while keeping capitalized/compound skills ("Spring-\nBoot"), common compound prefixes,
# and date ranges intact.
_LINE_WRAP_HYPHEN = re.compile(r"([a-z]{2,})-\n([a-z]{2,})")
_COMPOUND_PREFIXES = frozenset(
    {
        "well",
        "cross",
        "full",
        "front",
        "back",
        "end",
        "self",
        "non",
        "pre",
        "post",
        "co",
        "re",
        "multi",
        "real",
        "long",
        "short",
        "high",
        "low",
    }
)


class NormalizationRule(Protocol):
    """Strategy interface for one ordered CV text normalization step."""

    def apply(self, text: str) -> str:
        """Transform text and return the normalized result."""


class UnicodeNfkcRule:
    """Repairs Unicode presentation ligatures (fi, fl, ff) via NFKC folding."""

    def apply(self, text: str) -> str:
        return unicodedata.normalize("NFKC", text)


class InvisibleAndSoftHyphenRule:
    """Strips zero-width, bidi, and soft-hyphen characters and replaces PUA icon glyphs."""

    def apply(self, text: str) -> str:
        cleaned = text.replace("\x00", "").replace("\r\n", "\n").replace("\r", "\n")
        cleaned = _INVISIBLE_AND_SOFT_HYPHEN.sub("", cleaned)
        return _PUA_ICONS.sub(" ", cleaned)


class MarkdownNoiseStripRule:
    """Strips pymupdf4llm Markdown syntax while preserving content and logical lines."""

    def apply(self, text: str) -> str:
        cleaned = _MD_TABLE_DIVIDER.sub("", text)
        cleaned = _MD_HEADING_PREFIX.sub("", cleaned)
        cleaned = _MD_LINK.sub(r"\1", cleaned)
        cleaned = _MD_BOLD_STARS.sub(r"\1", cleaned)
        cleaned = _MD_ITALIC_STARS.sub(r"\1", cleaned)
        cleaned = _MD_BOLD_UNDERSCORES.sub(r"\1", cleaned)
        cleaned = _MD_BACKTICKS.sub(r"\1", cleaned)
        return "\n".join(self._trim_outer_table_pipes(line) for line in cleaned.splitlines())

    @staticmethod
    def _trim_outer_table_pipes(line: str) -> str:
        stripped = line.strip()
        if stripped.startswith("|") and stripped.endswith("|") and len(stripped) > 1:
            inner = stripped[1:-1]
            cells = [cell.strip() for cell in inner.split("|")]
            return " | ".join(cell for cell in cells if cell)
        return line


class LineWrapHyphenJoinRule:
    """Rejoins lowercase words broken across lines with a trailing hyphen."""

    def apply(self, text: str) -> str:
        return _LINE_WRAP_HYPHEN.sub(self._replace_match, text)

    @staticmethod
    def _replace_match(match: re.Match[str]) -> str:
        left, right = match.group(1), match.group(2)
        if left in _COMPOUND_PREFIXES:
            return f"{left}-{right}"
        return f"{left}{right}"


class WhitespaceCollapseRule:
    """Collapses horizontal whitespace per line while preserving single line breaks."""

    def apply(self, text: str) -> str:
        lines = [_MULTI_SPACES.sub(" ", line).strip() for line in text.splitlines()]
        joined = "\n".join(lines)
        return _MULTI_BLANK_LINES.sub("\n\n", joined).strip()


def default_normalization_rules() -> tuple[NormalizationRule, ...]:
    """Return the default ordered normalization pipeline for scoring-ready CV text."""
    return (
        UnicodeNfkcRule(),
        InvisibleAndSoftHyphenRule(),
        MarkdownNoiseStripRule(),
        LineWrapHyphenJoinRule(),
        WhitespaceCollapseRule(),
    )
