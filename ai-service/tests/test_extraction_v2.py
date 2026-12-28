import io
import time
import zipfile
from types import SimpleNamespace
from unittest.mock import MagicMock

import docx
import pymupdf
import pytest

from app.exceptions import ExtractionError, TransientExtractionError
from app.extraction.docx_extractor import DocxExtractor
from app.extraction.docx_security import DocxRelationshipPolicy
from app.extraction.limits import ExtractionLimits
from app.extraction.normalization import (
    LineWrapHyphenJoinRule,
    MarkdownNoiseStripRule,
    WhitespaceCollapseRule,
)
from app.extraction.ocr_provider import (
    DailyOcrBudget,
    GeminiVisionOcrAdapter,
    NoOpOcrProvider,
    OcrPageResult,
)
from app.extraction.pdf_extractor import PdfLayoutExtractor
from app.extraction.pdf_quality import PageQualityEvaluator, PageQualityVerdict
from app.extraction.pdf_strategies import OcrPageStrategy
from app.extraction.text_normalizer import EXTRACTOR_VERSION, CvTextNormalizer

_HYPERLINK_REL = (
    "http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink"
)
_TEMPLATE_REL = (
    "http://schemas.openxmlformats.org/officeDocument/2006/relationships/attachedTemplate"
)


def _rels_xml(rel_type: str, target: str, target_mode: str = "External") -> bytes:
    return (
        '<?xml version="1.0" encoding="UTF-8"?>'
        '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
        f'<Relationship Id="rId1" Type="{rel_type}" Target="{target}" TargetMode="{target_mode}"/>'
        "</Relationships>"
    ).encode()


@pytest.mark.parametrize(
    "target",
    [
        "https://linkedin.com/in/kasun-dev",
        "http://example.com/portfolio",
        "mailto:kasun@example.com",
    ],
)
def test_relationship_policy_counts_zero_ignored_for_safe_hyperlinks(target: str):
    policy = DocxRelationshipPolicy()
    assert policy.count_ignored_external_links(_rels_xml(_HYPERLINK_REL, target)) == 0


@pytest.mark.parametrize(
    ("rel_type", "target"),
    [
        (_TEMPLATE_REL, "file:///C:/Users/nimal/resume.dotm"),
        (_HYPERLINK_REL, "tel:+94771234567"),
        (_HYPERLINK_REL, "linkedin.com/in/nimal"),
        (_HYPERLINK_REL, "mailto:nimal perera@example.com"),
        (_HYPERLINK_REL, "file:///etc/passwd"),
        (_HYPERLINK_REL, "javascript:alert(1)"),
        (_HYPERLINK_REL, "mailto:"),
    ],
)
def test_relationship_policy_ignores_non_allowlisted_external_links(rel_type: str, target: str):
    policy = DocxRelationshipPolicy()
    assert policy.count_ignored_external_links(_rels_xml(rel_type, target)) == 1


def test_relationship_policy_ignores_malformed_xml():
    policy = DocxRelationshipPolicy()
    assert policy.count_ignored_external_links(b"<Relationships><broken") == 0


def test_docx_validator_blocks_utf16_doctype():
    from app.extraction.docx_security import DocxArchiveValidator

    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("[Content_Types].xml", "<Types/>")
        zf.writestr("word/document.xml", "<!DOCTYPE foo>".encode("utf-16-le"))

    with pytest.raises(ExtractionError, match="Unsafe XML"):
        DocxArchiveValidator().validate(buf.getvalue())


def test_docx_extractor_accepts_hyperlinks_and_extracts_sdts_textboxes_nested_tables_and_footers():
    document = docx.Document()
    section = document.sections[0]
    section.different_first_page_header_footer = True
    section.first_page_header.paragraphs[0].text = "Nimali Perera"
    section.footer.paragraphs[0].text = "Footer Contact Info"

    from lxml import etree

    ns_w = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    ns_mc = "http://schemas.openxmlformats.org/markup-compatibility/2006"
    document.element.body.append(
        etree.fromstring(
            f'<w:sdt xmlns:w="{ns_w}"><w:sdtContent>'
            "<w:p><w:r><w:t>SDT Summary: Cloud Architect</w:t></w:r></w:p>"
            "</w:sdtContent></w:sdt>"
        )
    )
    document.element.body.append(
        etree.fromstring(
            f'<w:p xmlns:w="{ns_w}" xmlns:mc="{ns_mc}"><w:r>'
            "<mc:AlternateContent>"
            '<mc:Choice Requires="wps"><w:txbxContent>'
            "<w:p><w:r><w:t>Unique Textbox Skill: Terraform</w:t></w:r></w:p>"
            "</w:txbxContent></mc:Choice>"
            "<mc:Fallback><w:txbxContent>"
            "<w:p><w:r><w:t>Unique Textbox Skill: Terraform</w:t></w:r></w:p>"
            "</w:txbxContent></mc:Fallback>"
            "</mc:AlternateContent></w:r></w:p>"
        )
    )
    outer = document.add_table(rows=1, cols=2)
    outer.cell(0, 0).text = "Database"
    nested = outer.cell(0, 1).add_table(rows=1, cols=1)
    nested.cell(0, 0).text = "PostgreSQL 16"

    buf = io.BytesIO()
    document.save(buf)
    extractor = DocxExtractor(CvTextNormalizer())
    result = extractor.extract(buf.getvalue())

    assert result.extractor_version == EXTRACTOR_VERSION
    assert "Nimali Perera" in result.extracted_text
    assert "SDT Summary: Cloud Architect" in result.extracted_text
    assert result.extracted_text.count("Unique Textbox Skill: Terraform") == 1
    assert "PostgreSQL 16" in result.extracted_text
    assert "Footer Contact Info" in result.extracted_text


@pytest.mark.parametrize(
    ("rel_type", "target"),
    [
        (_TEMPLATE_REL, "file:///C:/Users/nimal/MyTemplate.dotx"),
        (_HYPERLINK_REL, "tel:+94771234567"),
        (_HYPERLINK_REL, "linkedin.com/in/nimal"),
        (_HYPERLINK_REL, "mailto:nimal perera@example.com"),
        (_HYPERLINK_REL, "file:///Users/nimal/portfolio.pdf"),
        (_HYPERLINK_REL, "https://github.com/example"),
    ],
)
def test_docx_extractor_accepts_real_word_links_and_templates(rel_type: str, target: str):
    document = docx.Document()
    document.add_paragraph("Senior Java Engineer with Spring Boot and PostgreSQL experience")
    document.part.relate_to(target, rel_type, is_external=True)
    buf = io.BytesIO()
    document.save(buf)

    result = DocxExtractor(CvTextNormalizer()).extract(buf.getvalue())
    assert "Senior Java Engineer" in result.extracted_text


def test_docx_extractor_accepts_embedded_excel_chart_and_repetitive_bullet_styles():
    document = docx.Document()
    document.add_paragraph("Senior Data Engineer with Python, SQL, and Power BI experience")
    raw_docx = io.BytesIO()
    document.save(raw_docx)

    # Inject an embedded Excel chart part + a highly compressible bullet-style XML entry (>50:1).
    patched = io.BytesIO()
    bullet_styles = "<style/>" * 500
    with (
        zipfile.ZipFile(io.BytesIO(raw_docx.getvalue()), "r") as src,
        zipfile.ZipFile(patched, "w", compression=zipfile.ZIP_DEFLATED) as dst,
    ):
        for item in src.infolist():
            dst.writestr(item, src.read(item.filename))
        dst.writestr("word/embeddings/Microsoft_Excel_Worksheet1.xlsx", b"PK\x03\x04chart-bytes")
        dst.writestr("word/numbering_extra.xml", f"<numbering>{bullet_styles}</numbering>")

    result = DocxExtractor(CvTextNormalizer()).extract(patched.getvalue())
    assert "Senior Data Engineer" in result.extracted_text


def test_docx_extractor_still_blocks_macros_and_dtd():
    document = docx.Document()
    document.add_paragraph("Resume text")
    raw = io.BytesIO()
    document.save(raw)

    macro_buf = io.BytesIO()
    with (
        zipfile.ZipFile(io.BytesIO(raw.getvalue()), "r") as src,
        zipfile.ZipFile(macro_buf, "w", compression=zipfile.ZIP_DEFLATED) as dst,
    ):
        for item in src.infolist():
            dst.writestr(item, src.read(item.filename))
        dst.writestr("word/vbaProject.bin", b"macro-bytes")

    with pytest.raises(ExtractionError, match="Macro"):
        DocxExtractor(CvTextNormalizer()).extract(macro_buf.getvalue())


def test_normalization_rules_strip_markdown_join_hyphens_and_preserve_newlines():
    md = MarkdownNoiseStripRule().apply(
        "## **Skills**\n| Java | Spring |\n| --- | --- |\n[GitHub](https://github.com/dev)"
    )
    assert "#" not in md
    assert "**" not in md
    assert "---" not in md
    assert "Java | Spring" in md
    assert "GitHub" in md
    assert "https://github.com/dev" not in md

    joined = LineWrapHyphenJoinRule().apply(
        "micro-\nservices, cross-\nfunctional, and Spring-\nBoot 2020-\n2024"
    )
    assert "microservices" in joined
    assert "cross-functional" in joined
    assert "Spring-\nBoot" in joined
    assert "2020-\n2024" in joined

    star_md = MarkdownNoiseStripRule().apply("C* / *nix and *emphasized* role")
    assert "C* / *nix" in star_md
    assert "emphasized" in star_md
    assert "*emphasized*" not in star_md

    collapsed = WhitespaceCollapseRule().apply("Line   one\n\n\n\nLine\t\ttwo")
    assert collapsed == "Line one\n\nLine two"


def test_page_quality_evaluator_detects_hybrid_cid_and_low_alnum():
    evaluator = PageQualityEvaluator()

    hybrid = evaluator.evaluate(
        page_index=0,
        text="Kasun Silva Senior Engineer Colombo",
        image_coverage_ratio=0.72,
    )
    assert not hybrid.passed
    assert "HYBRID_IMAGE_HEAVY" in hybrid.reasons

    cid = evaluator.evaluate(
        page_index=0,
        text="(cid:12) (cid:13) (cid:14) Experience in building APIs for enterprise systems.",
        image_coverage_ratio=0.0,
    )
    assert not cid.passed
    assert "BROKEN_CMAP_CID" in cid.reasons

    noisy = evaluator.evaluate(
        page_index=0,
        text="*** ### --- ||| === +++ *** ### --- ||| === +++ *** ### --- |||",
        image_coverage_ratio=0.0,
    )
    assert not noisy.passed
    assert "LOW_ALNUM_RATIO" in noisy.reasons

    blank = evaluator.evaluate(
        page_index=0, text="", image_coverage_ratio=0.0, is_visually_blank=True
    )
    assert blank.passed


def test_pdf_extractor_falls_back_to_next_strategy_when_primary_degrades():
    doc = pymupdf.open()
    page = doc.new_page(width=595, height=842)
    page.insert_text((40, 80), "Valid Software Engineer CV Content " * 4)
    pdf_bytes = doc.tobytes()

    primary = MagicMock()
    primary.name.return_value = "bad-primary"
    primary.extract_page.return_value = "(cid:1) (cid:2) (cid:3)"

    fallback = MagicMock()
    fallback.name.return_value = "good-fallback"
    fallback.extract_page.return_value = (
        "Senior Backend Engineer with 7 years Java, Spring Boot, PostgreSQL, and Docker."
    )

    extractor = PdfLayoutExtractor(CvTextNormalizer(), strategies=(primary, fallback))
    result = extractor.extract(pdf_bytes)

    assert not result.empty_or_scanned
    assert result.extractor == "good-fallback"
    assert "Senior Backend Engineer" in result.extracted_text
    assert result.degraded_pages == []
    fallback.extract_page.assert_called_once()


def test_pdf_extractor_propagates_transient_error_and_enforces_deadline():
    doc = pymupdf.open()
    pix = pymupdf.Pixmap(pymupdf.csRGB, pymupdf.IRect(0, 0, 200, 280), False)
    pix.clear_with(120)
    for _ in range(2):
        page = doc.new_page(width=595, height=842)
        page.insert_image(pymupdf.Rect(40, 80, 555, 760), pixmap=pix)
    pdf_bytes = doc.tobytes()

    transient_strategy = MagicMock()
    transient_strategy.name.return_value = "mock-ocr"
    transient_strategy.extract_page.side_effect = TransientExtractionError("Gemini 503")

    extractor = PdfLayoutExtractor(CvTextNormalizer(), strategies=(transient_strategy,))
    with pytest.raises(TransientExtractionError, match="Gemini 503"):
        extractor.extract(pdf_bytes)

    def slow_extract(_doc, _page_index):
        time.sleep(0.08)
        return "Some short text"

    slow_strategy = MagicMock()
    slow_strategy.name.return_value = "slow-ocr"
    slow_strategy.extract_page.side_effect = slow_extract

    timed_extractor = PdfLayoutExtractor(
        CvTextNormalizer(),
        limits=ExtractionLimits(timeout_seconds=0.05),
        strategies=(slow_strategy,),
    )
    with pytest.raises(TransientExtractionError, match="time limit"):
        timed_extractor.extract(pdf_bytes)


def test_daily_ocr_budget_and_gemini_adapter_raise_transient_for_retry():
    budget = DailyOcrBudget(max_pages_per_day=1)
    assert budget.remaining() == 1
    assert budget.try_consume() is True
    assert budget.try_consume() is False
    assert budget.remaining() == 0

    fake_client = MagicMock()
    fake_client.models.generate_content.return_value = SimpleNamespace(
        text="  Senior Python Engineer  ",
        usage_metadata=SimpleNamespace(prompt_token_count=250, candidates_token_count=12),
    )
    adapter = GeminiVisionOcrAdapter(
        api_key="test-key",
        model_name="gemini-2.5-flash-lite",
        max_output_tokens=1500,
        daily_budget=DailyOcrBudget(max_pages_per_day=1),
        client=fake_client,
    )
    assert adapter.is_available() is True
    res1 = adapter.extract_page(b"img", "image/jpeg", 0)
    assert res1 == OcrPageResult(text="Senior Python Engineer", input_tokens=250, output_tokens=12)

    # Exhausted daily budget raises TransientExtractionError so CV stays PENDING.
    with pytest.raises(TransientExtractionError, match="budget"):
        adapter.extract_page(b"img", "image/jpeg", 1)
    assert fake_client.models.generate_content.call_count == 1

    # Upstream API error raises TransientExtractionError so CV stays PENDING.
    failing_client = MagicMock()
    failing_client.models.generate_content.side_effect = RuntimeError("503 Unavailable")
    failing_adapter = GeminiVisionOcrAdapter(
        api_key="test-key",
        daily_budget=DailyOcrBudget(max_pages_per_day=5),
        client=failing_client,
    )
    with pytest.raises(TransientExtractionError, match="temporarily unavailable"):
        failing_adapter.extract_page(b"img", "image/jpeg", 0)

    # Permanent 403/404 APIError skips OCR instead of looping as 503 forever.
    from google.genai import errors as genai_errors

    perm_client = MagicMock()
    perm_client.models.generate_content.side_effect = genai_errors.APIError(
        code=403, response_json={"error": {"message": "forbidden"}}
    )
    perm_adapter = GeminiVisionOcrAdapter(
        api_key="test-key",
        daily_budget=DailyOcrBudget(max_pages_per_day=5),
        client=perm_client,
    )
    assert perm_adapter.extract_page(b"img", "image/jpeg", 0).text == ""

    # Remaining deadline <= 0 fails fast with TransientExtractionError without calling Gemini.
    assert perm_client.models.generate_content.call_count == 1
    with pytest.raises(TransientExtractionError, match="time limit"):
        perm_adapter.extract_page(b"img", "image/jpeg", 0, timeout_seconds=0.0)
    assert perm_client.models.generate_content.call_count == 1

    # Detects MAX_TOKENS truncation warning flag.
    trunc_client = MagicMock()
    trunc_client.models.generate_content.return_value = SimpleNamespace(
        text="Partial CV...",
        usage_metadata=SimpleNamespace(prompt_token_count=200, candidates_token_count=2500),
        candidates=[SimpleNamespace(finish_reason="MAX_TOKENS")],
    )
    trunc_adapter = GeminiVisionOcrAdapter(
        api_key="test-key",
        daily_budget=DailyOcrBudget(max_pages_per_day=5),
        client=trunc_client,
    )
    assert trunc_adapter.extract_page(b"img", "image/jpeg", 0).truncated is True

    assert NoOpOcrProvider().is_available() is False
    assert NoOpOcrProvider().extract_page(b"img", "image/jpeg", 0).text == ""


def test_pdf_extractor_marks_hybrid_160_char_header_as_empty_or_scanned():
    doc = pymupdf.open()
    pix = pymupdf.Pixmap(pymupdf.csRGB, pymupdf.IRect(0, 0, 200, 280), False)
    pix.clear_with(150)
    page = doc.new_page(width=595, height=842)
    page.insert_image(pymupdf.Rect(40, 140, 555, 790), pixmap=pix)
    pdf_bytes = doc.tobytes()

    header_only = (
        "Kasun Silva | Senior Software Engineer | Colombo, Sri Lanka | "
        "kasun.silva@example.com | +94 77 123 4567 | github.com/kasun-dev | "
        "Backend Architect 8 Years"
    )
    strategy = MagicMock()
    strategy.name.return_value = "mock-primary"
    strategy.extract_page.return_value = header_only

    result = PdfLayoutExtractor(CvTextNormalizer(), strategies=(strategy,)).extract(pdf_bytes)
    assert result.empty_or_scanned is True
    assert "HYBRID_IMAGE_HEAVY" in result.quality_warnings


def test_pdf_extractor_skips_pure_white_full_page_scanned_image():
    doc = pymupdf.open()
    white_pix = pymupdf.Pixmap(pymupdf.csRGB, pymupdf.IRect(0, 0, 200, 280), False)
    white_pix.clear_with(255)
    page = doc.new_page(width=595, height=842)
    page.insert_image(pymupdf.Rect(0, 0, 595, 842), pixmap=white_pix)
    pdf_bytes = doc.tobytes()

    strategy = MagicMock()
    strategy.name.return_value = "mock-ocr"
    strategy.extract_page.return_value = "should not be called"

    result = PdfLayoutExtractor(CvTextNormalizer(), strategies=(strategy,)).extract(pdf_bytes)
    assert result.empty_or_scanned is True
    strategy.extract_page.assert_not_called()


def test_docx_collector_extracts_sdt_wrapped_table_rows_and_cells():
    document = docx.Document()
    from lxml import etree

    ns_w = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    tbl_xml = (
        f'<w:tbl xmlns:w="{ns_w}">'
        "<w:sdt><w:sdtContent>"
        "<w:tr><w:sdt><w:sdtContent>"
        "<w:tc><w:p><w:r><w:t>SDT Row Skill: Rust and Go</w:t></w:r></w:p></w:tc>"
        "</w:sdtContent></w:sdt></w:tr>"
        "</w:sdtContent></w:sdt>"
        "</w:tbl>"
    )
    document.element.body.append(etree.fromstring(tbl_xml))
    buf = io.BytesIO()
    document.save(buf)

    result = DocxExtractor(CvTextNormalizer()).extract(buf.getvalue())
    assert "SDT Row Skill: Rust and Go" in result.extracted_text


def test_ocr_page_strategy_enforces_per_document_cap():
    provider = MagicMock()
    provider.name.return_value = "mock-ocr"
    provider.is_available.return_value = True
    provider.extract_page.return_value = OcrPageResult(text="Recovered text")

    doc = pymupdf.open()
    doc.new_page(width=595, height=842)
    doc.new_page(width=595, height=842)

    strategy = OcrPageStrategy(provider, max_pages_per_doc=1)
    strategy.reset_document_counter()
    assert strategy.extract_page(doc, 0) == "Recovered text"
    assert strategy.extract_page(doc, 1) == ""
    assert provider.extract_page.call_count == 1


def test_quality_verdict_scoring_prefers_clean_over_cid_text():
    evaluator = PageQualityEvaluator()
    clean = evaluator.evaluate(
        page_index=0, text="Java Spring Boot PostgreSQL Engineer " * 3, image_coverage_ratio=0.0
    )
    noisy = evaluator.evaluate(
        page_index=0, text="(cid:1) (cid:2) (cid:3) (cid:4) " * 10, image_coverage_ratio=0.0
    )
    assert isinstance(clean, PageQualityVerdict)
    assert clean.quality_score() > noisy.quality_score()
