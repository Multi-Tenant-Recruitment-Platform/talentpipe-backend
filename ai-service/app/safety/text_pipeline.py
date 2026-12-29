import re
import unicodedata

_CONTROL_AND_INVISIBLE_RE = re.compile(
    r"[\x00-\x08\x0b\x0c\x0e-\x1f\x7f"
    r"\u00ad\u200b-\u200d\u2060\ufeff"
    r"\u202a-\u202e\u2066-\u2069]"
)
_UNICODE_TAG_START = 0xE0000
_UNICODE_TAG_END = 0xE007F


def normalize_for_safety(text: str) -> str:
    """Apply NFKC folding and strip control, zero-width, bidi, and Unicode tag characters.

    Always run this BEFORE PII redaction so embedded invisible characters cannot break
    redaction patterns and later get stripped to reassemble raw PII.
    """
    folded = unicodedata.normalize("NFKC", text)
    cleaned = _CONTROL_AND_INVISIBLE_RE.sub("", folded)
    if any(_UNICODE_TAG_START <= ord(ch) <= _UNICODE_TAG_END for ch in cleaned):
        return "".join(
            ch for ch in cleaned if not (_UNICODE_TAG_START <= ord(ch) <= _UNICODE_TAG_END)
        )
    return cleaned
