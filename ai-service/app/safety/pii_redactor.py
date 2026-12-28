import re
from collections.abc import Sequence
from dataclasses import dataclass
from typing import Protocol

_MAX_HEADER_SCAN_LINES = 3
_HEADING_AND_ROLE_WORDS = frozenset(
    {
        "curriculum",
        "vitae",
        "resume",
        "cv",
        "summary",
        "profile",
        "objective",
        "experience",
        "education",
        "skills",
        "projects",
        "certifications",
        "contact",
        "references",
        "senior",
        "junior",
        "associate",
        "lead",
        "principal",
        "staff",
        "intern",
        "software",
        "backend",
        "frontend",
        "fullstack",
        "full",
        "stack",
        "web",
        "mobile",
        "data",
        "cloud",
        "devops",
        "qa",
        "systems",
        "technical",
        "engineer",
        "developer",
        "architect",
        "manager",
        "analyst",
        "consultant",
        "specialist",
        "director",
        "java",
        "python",
        "spring",
        "boot",
        "react",
        "node",
        "bsc",
        "msc",
        "beng",
        "meng",
        "phd",
        "mba",
        "ba",
        "ma",
        "bachelor",
        "master",
        "degree",
        "diploma",
        "honours",
        "honors",
        "computer",
        "science",
        "information",
        "technology",
        "engineering",
        "university",
        "college",
        "institute",
        "academy",
        "school",
        "polytechnic",
        "of",
        "in",
        "and",
        "sliit",
        "nsbm",
        "nibm",
        "ucsc",
        "uom",
        "uoc",
        "mit",
    }
)
_NAME_TOKEN_PATTERN = re.compile(r"^(?:[^\W\d_]|['\u2019.-])+$")
_SEGMENT_SPLIT_PATTERN = re.compile(r"[,|/\u2022]|\*\*|(?:\s+-\s+)")
# What can stand before the name: Markdown from the PDF extractor, a masked title, a label.
_BEFORE_NAME_PATTERN = re.compile(
    r"^(?:[\s#*_]|\[GENDER_REDACTED\]|(?:full\s+)?name\s*[:-])*", re.IGNORECASE
)
_SPLIT_BOLD_PATTERN = re.compile(r"\*\*\s+\*\*")


class TextRedactor(Protocol):
    """Minimal contract shared by CV and job-advert privacy redactors."""

    def redact(self, text: str) -> str:
        """Return text with this policy's target personal details masked."""


class RedactionRule(Protocol):
    """Strategy contract for a single ordered PII redaction step."""

    def apply(self, text: str) -> str:
        """Return text with this rule's target PII masked."""


@dataclass(frozen=True)
class RegexRule:
    """Reusable regex-based redaction handler."""

    pattern: re.Pattern[str]
    replacement: str

    @classmethod
    def from_pattern(cls, raw_pattern: str, replacement: str, flags: int = 0) -> "RegexRule":
        """Compile a regex pattern once at construction."""
        return cls(pattern=re.compile(raw_pattern, flags), replacement=replacement)

    def apply(self, text: str) -> str:
        return self.pattern.sub(self.replacement, text)


class NameHeaderRule:
    """Masks the candidate name found in the top header lines, there and wherever it recurs.

    The PDF extractor returns Markdown, so the name is usually bold or a heading.
    """

    def apply(self, text: str) -> str:
        lines = text.splitlines()
        inspected = 0
        for idx, line in enumerate(lines):
            if not line.strip():
                continue
            inspected += 1
            name = self._find_name(line)
            if name is not None:
                lines[idx] = _SPLIT_BOLD_PATTERN.sub(" ", line)
                pattern = r"[\s*_]+".join(re.escape(token) for token in name.split())
                return re.sub(
                    rf"(?<!\w){pattern}(?!\w)",
                    "[NAME_REDACTED]",
                    "\n".join(lines),
                    flags=re.IGNORECASE,
                )
            if inspected >= _MAX_HEADER_SCAN_LINES:
                break
        return text

    def _find_name(self, line: str) -> str | None:
        content = _SPLIT_BOLD_PATTERN.sub(" ", line)
        content = content[_BEFORE_NAME_PATTERN.match(content).end() :]
        candidate = _SEGMENT_SPLIT_PATTERN.split(content, maxsplit=1)[0].strip(" *_")
        return candidate if self._looks_like_person_name(candidate) else None

    def _looks_like_person_name(self, segment: str) -> bool:
        tokens = segment.split()
        if not 2 <= len(tokens) <= 4:
            return False
        for token in tokens:
            if not token[0].isupper() or not _NAME_TOKEN_PATTERN.match(token):
                return False
            if token.rstrip(".,").casefold() in _HEADING_AND_ROLE_WORDS:
                return False
        return True


def _contact_rules() -> tuple[RedactionRule, ...]:
    # Shared by CVs and job adverts without masking capitalized job titles.
    return (
        RegexRule.from_pattern(
            r"\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b",
            "[EMAIL_REDACTED]",
        ),
        RegexRule.from_pattern(
            r"(?:https?://[^\s<>\"']+|www\.[^\s<>\"']+|(?:linkedin\.com|github\.com)/[^\s<>\"']+)",
            "[URL_REDACTED]",
        ),
        RegexRule.from_pattern(
            r"(?<!\d)(?:\+\d{1,3}(?:[\s().-]*\d){7,12}"
            r"|\(\d{3}\)\s*\d{3}[\s.-]?\d{4}"
            r"|0\d{2}[\s.-]\d{3}[\s.-]?\d{4}"
            r"|0\d{9})(?!\d)",
            "[PHONE_REDACTED]",
        ),
        RegexRule.from_pattern(
            r"\b(?:\d{9}[VvXx]|(?:19|20)\d{10})\b",
            "[NIC_REDACTED]",
        ),
    )


_CV_NAME_LABELS = r"name|full\s+name|contact"
_JOB_NAME_LABELS = (
    r"name|full\s+name|contact|hiring\s+manager|recruiter"
    r"|apply\s+to|reach\s+out\s+to|send\s+(?:your\s+)?cv\s+to|email\s+to|attn"
)


def _labeled_name_rule(labels: str) -> RedactionRule:
    return RegexRule.from_pattern(
        rf"(?im)(\b(?:{labels})\s*:\s*)"
        r"[A-Z][A-Za-z'.-]+(?:\s+[A-Z][A-Za-z'.-]+){0,3}",
        r"\1[NAME_REDACTED]",
    )


def _labeled_line_rule(labels: str, placeholder: str) -> RedactionRule:
    return RegexRule.from_pattern(
        rf"(?im)(\b(?:{labels})\s*:\s*)[^\r\n]+",
        rf"\1{placeholder}",
    )


def _labeled_token_rule(labels: str, placeholder: str) -> RedactionRule:
    return RegexRule.from_pattern(
        rf"(?im)(\b(?:{labels})\s*:\s*)[A-Za-z0-9-]+",
        rf"\1{placeholder}",
    )


def _privacy_rules() -> tuple[RedactionRule, ...]:
    # Order matters: emails and URLs precede names so domain/profile tokens never linger.
    return (
        *_contact_rules(),
        RegexRule.from_pattern(
            r"(?:\b(?:male|female|he/him|she/her|they/them|non-binary)\b|\b(?:mr|mrs|ms)\.)",
            "[GENDER_REDACTED]",
            flags=re.IGNORECASE,
        ),
        _labeled_name_rule(_CV_NAME_LABELS),
        _labeled_line_rule(r"(?:home\s+|residential\s+)?address", "[ADDRESS_REDACTED]"),
        _labeled_line_rule(r"dob|date\s+of\s+birth", "[DOB_REDACTED]"),
        _labeled_token_rule(r"passport(?:\s+(?:no|number))?", "[PASSPORT_REDACTED]"),
        NameHeaderRule(),
    )


def _job_contact_rules() -> tuple[RedactionRule, ...]:
    # Redact labeled contact names without touching capitalized job titles.
    return (
        *_contact_rules(),
        _labeled_name_rule(_JOB_NAME_LABELS),
    )


class CvPiiRedactor:
    """Applies a composable privacy pipeline before sending CV text to external LLMs.

    Direct personal identifiers, contact details, URLs, and gender markers are always masked
    regardless of `blind_mode`, while university and degree text stays intact so the LLM can
    evaluate education requirements. Human-reviewer anonymization is handled by `blind_mode`.
    """

    def __init__(self, extra_rules: Sequence[RedactionRule] = ()):
        self._rules: tuple[RedactionRule, ...] = (*_privacy_rules(), *extra_rules)

    def redact(self, cv_text: str, *, blind_mode: bool = True) -> str:
        """Mask direct personal and contact identifiers while keeping education and timelines."""
        _ = blind_mode
        return _apply_rules(self._rules, cv_text)


class JobContactRedactor:
    """Masks contact identifiers and labeled names in job adverts without altering role titles."""

    def __init__(self, extra_rules: Sequence[RedactionRule] = ()):
        self._rules: tuple[RedactionRule, ...] = (*_job_contact_rules(), *extra_rules)

    def redact(self, text: str) -> str:
        """Mask emails, phone numbers, URLs, NICs, and labeled contact names."""
        return _apply_rules(self._rules, text)


def _apply_rules(rules: tuple[RedactionRule, ...], text: str) -> str:
    sanitized = text
    for rule in rules:
        sanitized = rule.apply(sanitized)
    return sanitized
