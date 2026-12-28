"""Repeatable CV extraction accuracy benchmark CLI.

Usage:
    python -m evals.cv_extraction_benchmark --synthetic
    python -m evals.cv_extraction_benchmark --corpus ./local_cvs --json-out eval-report.json
"""

from __future__ import annotations

import argparse
import io
import json
import re
import time
import zipfile
from dataclasses import asdict, dataclass
from pathlib import Path

import docx
import pymupdf

from app.extraction.docx_extractor import DocxExtractor
from app.extraction.extractor import DocumentExtractorFactory
from app.extraction.pdf_extractor import PdfLayoutExtractor
from app.extraction.text_normalizer import CvTextNormalizer
from app.safety.pii_redactor import CvPiiRedactor

_EMBEDDING_CHAR_LIMIT = 8_000
_HYPERLINK_REL = (
    "http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink"
)


@dataclass(frozen=True)
class BenchmarkCase:
    name: str
    data: bytes
    expected_text: str
    critical_tokens: tuple[str, ...] = ()
    ordered_anchors: tuple[str, ...] = ()
    expect_empty_or_scanned: bool = False
    expect_warning: str | None = None
    must_redact_name: str | None = None


@dataclass(frozen=True)
class CaseResult:
    name: str
    passed: bool
    format: str
    extractor: str
    empty_or_scanned: bool
    warnings: list[str]
    latency_ms: float
    char_count: int
    cer: float | None
    wer: float | None
    token_recall: float | None
    reading_order_score: float | None
    embedding_token_survival: float | None
    pii_name_redacted: bool | None
    error: str | None = None


def _edit_distance(seq_a: list[str] | str, seq_b: list[str] | str) -> int:
    if len(seq_a) < len(seq_b):
        seq_a, seq_b = seq_b, seq_a
    if not seq_b:
        return len(seq_a)
    prev = list(range(len(seq_b) + 1))
    for i, item_a in enumerate(seq_a, start=1):
        curr = [i]
        for j, item_b in enumerate(seq_b, start=1):
            cost = 0 if item_a == item_b else 1
            curr.append(min(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost))
        prev = curr
    return prev[-1]


def _normalize_for_metric(text: str) -> str:
    return re.sub(r"\s+", " ", text).strip().casefold()


def _compute_cer(expected: str, actual: str) -> float:
    exp = _normalize_for_metric(expected)
    act = _normalize_for_metric(actual)
    if not exp:
        return 0.0 if not act else 1.0
    return round(_edit_distance(exp, act) / len(exp), 4)


def _compute_wer(expected: str, actual: str) -> float:
    exp = _normalize_for_metric(expected).split()
    act = _normalize_for_metric(actual).split()
    if not exp:
        return 0.0 if not act else 1.0
    return round(_edit_distance(exp, act) / len(exp), 4)


def _compute_token_recall(tokens: tuple[str, ...], text: str) -> float | None:
    if not tokens:
        return None
    haystack = text.casefold()
    hits = sum(1 for token in tokens if token.casefold() in haystack)
    return round(hits / len(tokens), 4)


def _compute_order_score(anchors: tuple[str, ...], text: str) -> float | None:
    if len(anchors) < 2:
        return None
    haystack = text.casefold()
    positions = [haystack.find(anchor.casefold()) for anchor in anchors]
    pairs = 0
    ordered = 0
    for i in range(len(positions)):
        for j in range(i + 1, len(positions)):
            pairs += 1
            if positions[i] >= 0 and positions[j] >= 0 and positions[i] < positions[j]:
                ordered += 1
    return round(ordered / pairs, 4) if pairs else None


def _build_two_column_pdf() -> bytes:
    doc = pymupdf.open()
    page = doc.new_page(width=595, height=842)
    page.insert_htmlbox(
        pymupdf.Rect(240, 60, 560, 260),
        "<h2>EXPERIENCE</h2>"
        "<p>Senior Software Engineer at Acme Corp</p>"
        "<p>Delivered micro-\nservices with Of\ufb01ce and \ufb02exible APIs.</p>",
    )
    page.insert_htmlbox(
        pymupdf.Rect(40, 60, 200, 260),
        "<h3>SKILLS</h3><p>Python FastAPI</p><p>Java Spring Boot</p><p>PostgreSQL</p>",
    )
    return doc.tobytes()


def _build_hybrid_image_pdf() -> bytes:
    doc = pymupdf.open()
    page = doc.new_page(width=595, height=842)
    page.insert_text((40, 60), "Kasun Silva\nSenior Software Engineer\nColombo, Sri Lanka")
    # Paint a large rasterized image covering >70% of the page body (simulating Canva image export).
    pix = pymupdf.Pixmap(pymupdf.csRGB, pymupdf.IRect(0, 0, 200, 280), False)
    pix.clear_with(200)
    page.insert_image(pymupdf.Rect(40, 120, 555, 800), pixmap=pix)
    return doc.tobytes()


def _build_hyperlinked_docx() -> bytes:
    buf = io.BytesIO()
    rels_xml = (
        '<?xml version="1.0" encoding="UTF-8"?>'
        '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
        f'<Relationship Id="rId1" Type="{_HYPERLINK_REL}" '
        'Target="https://linkedin.com/in/kasun-dev" TargetMode="External"/>'
        f'<Relationship Id="rId2" Type="{_HYPERLINK_REL}" '
        'Target="mailto:kasun@example.com" TargetMode="External"/>'
        "</Relationships>"
    )
    document_xml = (
        '<?xml version="1.0" encoding="UTF-8"?>'
        '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" '
        'xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">'
        "<w:body>"
        "<w:p><w:r><w:t>Kasun Silva</w:t></w:r></w:p>"
        "<w:p><w:r><w:t>Senior Backend Engineer with 6 years Java Spring Boot</w:t></w:r></w:p>"
        '<w:p><w:hyperlink r:id="rId1"><w:r><w:t>LinkedIn Profile</w:t></w:r></w:hyperlink></w:p>'
        '<w:p><w:hyperlink r:id="rId2"><w:r><w:t>kasun@example.com</w:t></w:r></w:hyperlink></w:p>'
        "</w:body></w:document>"
    )
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("[Content_Types].xml", "<Types/>")
        zf.writestr("word/document.xml", document_xml)
        zf.writestr("word/_rels/document.xml.rels", rels_xml)
    return buf.getvalue()


def _build_complex_docx() -> bytes:
    """DOCX with SDT content control, AlternateContent text box, nested table, and footer."""
    document = docx.Document()
    section = document.sections[0]
    section.different_first_page_header_footer = True
    section.first_page_header.paragraphs[0].text = "Nimali Perera"
    section.footer.paragraphs[0].text = "Portfolio Reference Footer"

    ns_w = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    ns_mc = "http://schemas.openxmlformats.org/markup-compatibility/2006"
    body_xml = f"""
    <w:sdt xmlns:w="{ns_w}">
      <w:sdtContent>
        <w:p><w:r><w:t>SDT Summary: Cloud Architect with AWS and Kubernetes</w:t></w:r></w:p>
      </w:sdtContent>
    </w:sdt>
    """
    alt_xml = f"""
    <w:p xmlns:w="{ns_w}" xmlns:mc="{ns_mc}">
      <w:r>
        <mc:AlternateContent>
          <mc:Choice Requires="wps">
            <w:txbxContent>
              <w:p><w:r><w:t>Textbox Skill: Terraform</w:t></w:r></w:p>
            </w:txbxContent>
          </mc:Choice>
          <mc:Fallback>
            <w:txbxContent>
              <w:p><w:r><w:t>Textbox Skill: Terraform</w:t></w:r></w:p>
            </w:txbxContent>
          </mc:Fallback>
        </mc:AlternateContent>
      </w:r>
    </w:p>
    """
    from lxml import etree

    document.element.body.append(etree.fromstring(body_xml))
    document.element.body.append(etree.fromstring(alt_xml))
    outer = document.add_table(rows=1, cols=2)
    outer.cell(0, 0).text = "Core Stack"
    nested = outer.cell(0, 1).add_table(rows=1, cols=1)
    nested.cell(0, 0).text = "PostgreSQL and Redis"

    buf = io.BytesIO()
    document.save(buf)
    return buf.getvalue()


def build_synthetic_cases() -> list[BenchmarkCase]:
    return [
        BenchmarkCase(
            name="synthetic_two_column_pdf",
            data=_build_two_column_pdf(),
            expected_text=(
                "SKILLS Python FastAPI Java Spring Boot PostgreSQL "
                "EXPERIENCE Senior Software Engineer at Acme Corp "
                "Delivered microservices with Office and flexible APIs."
            ),
            critical_tokens=(
                "Python",
                "FastAPI",
                "Java Spring Boot",
                "PostgreSQL",
                "Senior Software Engineer",
                "Office",
                "flexible",
            ),
            ordered_anchors=("Java Spring Boot", "Senior Software Engineer at Acme Corp"),
        ),
        BenchmarkCase(
            name="synthetic_hybrid_image_pdf",
            data=_build_hybrid_image_pdf(),
            expected_text="",
            expect_empty_or_scanned=True,
            expect_warning="HYBRID_IMAGE_HEAVY",
        ),
        BenchmarkCase(
            name="synthetic_hyperlinked_docx",
            data=_build_hyperlinked_docx(),
            expected_text=(
                "Kasun Silva Senior Backend Engineer with 6 years Java Spring Boot "
                "LinkedIn Profile kasun@example.com"
            ),
            critical_tokens=("Java Spring Boot", "Senior Backend Engineer", "LinkedIn Profile"),
            must_redact_name="Kasun Silva",
        ),
        BenchmarkCase(
            name="synthetic_complex_docx",
            data=_build_complex_docx(),
            expected_text=(
                "Nimali Perera SDT Summary: Cloud Architect with AWS and Kubernetes "
                "Textbox Skill: Terraform Core Stack PostgreSQL and Redis "
                "Portfolio Reference Footer"
            ),
            critical_tokens=(
                "AWS",
                "Kubernetes",
                "Terraform",
                "PostgreSQL",
                "Redis",
                "Portfolio Reference Footer",
            ),
            must_redact_name="Nimali Perera",
        ),
    ]


def load_corpus_cases(corpus_dir: Path) -> list[BenchmarkCase]:
    cases: list[BenchmarkCase] = []
    for path in sorted(corpus_dir.iterdir()):
        if path.suffix.lower() not in {".pdf", ".docx"}:
            continue
        expected_path = path.with_suffix(".expected.txt")
        tokens_path = path.with_suffix(".tokens.json")
        expected_text = expected_path.read_text(encoding="utf-8") if expected_path.exists() else ""
        tokens: tuple[str, ...] = ()
        anchors: tuple[str, ...] = ()
        if tokens_path.exists():
            meta = json.loads(tokens_path.read_text(encoding="utf-8"))
            tokens = tuple(meta.get("critical_tokens", ()))
            anchors = tuple(meta.get("ordered_anchors", ()))
        cases.append(
            BenchmarkCase(
                name=path.name,
                data=path.read_bytes(),
                expected_text=expected_text,
                critical_tokens=tokens,
                ordered_anchors=anchors,
            )
        )
    return cases


def evaluate_case(
    factory: DocumentExtractorFactory, redactor: CvPiiRedactor, case: BenchmarkCase
) -> CaseResult:
    start = time.perf_counter()
    try:
        response = factory.extract(case.data)
    except Exception as exc:
        elapsed_ms = round((time.perf_counter() - start) * 1000, 2)
        return CaseResult(
            name=case.name,
            passed=False,
            format="UNKNOWN",
            extractor="error",
            empty_or_scanned=False,
            warnings=[],
            latency_ms=elapsed_ms,
            char_count=0,
            cer=None,
            wer=None,
            token_recall=None,
            reading_order_score=None,
            embedding_token_survival=None,
            pii_name_redacted=None,
            error=f"{type(exc).__name__}: {exc}",
        )

    elapsed_ms = round((time.perf_counter() - start) * 1000, 2)
    text = response.extracted_text
    cer = _compute_cer(case.expected_text, text) if case.expected_text else None
    wer = _compute_wer(case.expected_text, text) if case.expected_text else None
    recall = _compute_token_recall(case.critical_tokens, text)
    order = _compute_order_score(case.ordered_anchors, text)
    truncated = text[:_EMBEDDING_CHAR_LIMIT]
    survival = _compute_token_recall(case.critical_tokens, truncated)
    redacted_ok: bool | None = None
    if case.must_redact_name:
        redacted_text = redactor.redact(truncated, blind_mode=True)
        redacted_ok = case.must_redact_name.casefold() not in redacted_text.casefold()

    passed = (
        response.empty_or_scanned == case.expect_empty_or_scanned
        and (case.expect_warning is None or case.expect_warning in response.quality_warnings)
        and (recall is None or recall >= 1.0)
        and (order is None or order >= 1.0)
        and (redacted_ok is None or redacted_ok)
    )
    return CaseResult(
        name=case.name,
        passed=passed,
        format=response.format,
        extractor=response.extractor,
        empty_or_scanned=response.empty_or_scanned,
        warnings=list(response.quality_warnings),
        latency_ms=elapsed_ms,
        char_count=response.char_count,
        cer=cer,
        wer=wer,
        token_recall=recall,
        reading_order_score=order,
        embedding_token_survival=survival,
        pii_name_redacted=redacted_ok,
    )


def _format_markdown_table(results: list[CaseResult]) -> str:
    header = (
        "| Case | Pass | Format | Extractor | Chars | Recall | Order | CER | WER | "
        "Warnings | PII Redacted | ms |"
    )
    sep = "| --- | --- | --- | --- | ---: | ---: | ---: | ---: | ---: | --- | --- | ---: |"
    rows = [header, sep]
    for r in results:
        rows.append(
            f"| {r.name} | {'PASS' if r.passed else 'FAIL'} | {r.format} | {r.extractor} "
            f"| {r.char_count} | {r.token_recall} | {r.reading_order_score} "
            f"| {r.cer} | {r.wer} | {','.join(r.warnings) or '-'} "
            f"| {r.pii_name_redacted} | {r.latency_ms} |"
        )
    return "\n".join(rows)


def main() -> int:
    parser = argparse.ArgumentParser(description="Benchmark TalentPipe CV text extraction.")
    parser.add_argument("--synthetic", action="store_true", help="Run built-in synthetic fixtures.")
    parser.add_argument("--corpus", type=Path, help="Directory of anonymized PDF/DOCX CVs.")
    parser.add_argument("--json-out", type=Path, help="Optional JSON report output path.")
    args = parser.parse_args()

    cases: list[BenchmarkCase] = []
    if args.synthetic or not args.corpus:
        cases.extend(build_synthetic_cases())
    if args.corpus:
        cases.extend(load_corpus_cases(args.corpus))

    normalizer = CvTextNormalizer()
    factory = DocumentExtractorFactory(
        pdf_extractor=PdfLayoutExtractor(normalizer),
        docx_extractor=DocxExtractor(normalizer),
    )
    redactor = CvPiiRedactor()
    results = [evaluate_case(factory, redactor, case) for case in cases]
    print(_format_markdown_table(results))

    if args.json_out:
        args.json_out.write_text(
            json.dumps([asdict(r) for r in results], indent=2), encoding="utf-8"
        )
    return 0 if all(r.passed for r in results) else 1


if __name__ == "__main__":
    raise SystemExit(main())
