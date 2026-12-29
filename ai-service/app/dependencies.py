from functools import lru_cache

from app.config import Settings, get_settings
from app.extraction.docx_collector import DocxXmlCollector
from app.extraction.docx_extractor import DocxExtractor
from app.extraction.docx_security import DocxArchiveValidator
from app.extraction.extractor import DocumentExtractorFactory
from app.extraction.limits import ExtractionLimits
from app.extraction.ocr_provider import (
    DailyOcrBudget,
    GeminiVisionOcrAdapter,
    NoOpOcrProvider,
    OcrProvider,
)
from app.extraction.pdf_extractor import PdfLayoutExtractor
from app.extraction.pdf_quality import PageQualityEvaluator
from app.extraction.pdf_strategies import (
    OcrPageStrategy,
    PdfPageExtractionStrategy,
    PyMuPdf4LlmPageStrategy,
    PyMuPdfBlocksPageStrategy,
)
from app.extraction.text_normalizer import CvTextNormalizer
from app.llm.gemini_cv_details_provider import (
    GeminiCvDetailsConfig,
    GeminiCvDetailsProvider,
)
from app.llm.gemini_embedding_provider import GeminiEmbeddingConfig, GeminiEmbeddingProvider
from app.safety.embedding_cache import EmbeddingCache
from app.safety.injection_guard import PromptInjectionGuard
from app.safety.pii_redactor import CvPiiRedactor, JobContactRedactor
from app.services.cv_details_service import CvDetailsService
from app.services.embedding_service import (
    CvPreparationStrategy,
    EmbeddingPreparationRegistry,
    EmbeddingService,
    JobPreparationStrategy,
)


def build_extraction_limits() -> ExtractionLimits:
    """Build cohesive extraction limits from settings."""
    settings = get_settings()
    return ExtractionLimits(
        max_upload_bytes=settings.max_cv_upload_bytes,
        max_pdf_pages=settings.max_pdf_pages,
        max_docx_entries=settings.max_docx_entries,
        max_docx_uncompressed_bytes=settings.max_docx_uncompressed_bytes,
        max_docx_entry_bytes=settings.max_docx_entry_bytes,
        max_docx_compression_ratio=settings.max_docx_compression_ratio,
        max_output_chars=settings.max_extraction_output_chars,
        timeout_seconds=settings.extraction_timeout_seconds,
    )


def build_ocr_provider(settings: Settings) -> OcrProvider:
    """Return cost-bounded GeminiVisionOcrAdapter when OCR is explicitly enabled, else NoOp."""
    if not settings.ocr_enabled or not settings.gemini_api_key:
        return NoOpOcrProvider()
    return GeminiVisionOcrAdapter(
        api_key=settings.gemini_api_key,
        model_name=settings.ocr_model_name,
        max_output_tokens=settings.ocr_max_output_tokens,
        timeout_seconds=settings.ocr_timeout_seconds,
        daily_budget=DailyOcrBudget(max_pages_per_day=settings.ocr_daily_page_budget),
    )


@lru_cache(maxsize=1)
def get_extractor_factory() -> DocumentExtractorFactory:
    """Lazy singleton factory for quality-gated PDF/DOCX document extractors."""
    settings = get_settings()
    limits = build_extraction_limits()
    normalizer = CvTextNormalizer()
    ocr_provider = build_ocr_provider(settings)
    pdf_strategies: list[PdfPageExtractionStrategy] = [
        PyMuPdf4LlmPageStrategy(),
        PyMuPdfBlocksPageStrategy(),
    ]
    if ocr_provider.is_available():
        pdf_strategies.append(
            OcrPageStrategy(
                ocr_provider=ocr_provider,
                dpi=settings.ocr_dpi,
                max_dimension_px=settings.ocr_max_dimension_px,
                max_pages_per_doc=settings.ocr_max_pages_per_doc,
            )
        )
    return DocumentExtractorFactory(
        pdf_extractor=PdfLayoutExtractor(
            normalizer,
            limits=limits,
            strategies=pdf_strategies,
            quality_evaluator=PageQualityEvaluator(),
        ),
        docx_extractor=DocxExtractor(
            normalizer,
            limits=limits,
            archive_validator=DocxArchiveValidator(limits=limits),
            collector=DocxXmlCollector(),
        ),
    )


@lru_cache(maxsize=1)
def get_embedding_service() -> EmbeddingService:
    """Lazy singleton factory for embedding generation (overrideable in tests)."""
    settings = get_settings()
    provider_config = GeminiEmbeddingConfig(
        model_name=settings.gemini_embedding_model_name,
        output_dimensions=settings.gemini_embedding_dimensions,
        timeout_seconds=settings.embedding_timeout_seconds,
    )
    provider = GeminiEmbeddingProvider(api_key=settings.gemini_api_key, config=provider_config)
    injection_guard = PromptInjectionGuard()
    registry = EmbeddingPreparationRegistry(
        {
            "cv": CvPreparationStrategy(
                redactor=CvPiiRedactor(),
                injection_guard=injection_guard,
                max_chars=settings.max_embedding_input_chars,
            ),
            "job": JobPreparationStrategy(
                redactor=JobContactRedactor(),
                injection_guard=injection_guard,
                max_chars=settings.max_embedding_input_chars,
            ),
        }
    )
    cache = EmbeddingCache(max_size=settings.embedding_cache_max_size)
    return EmbeddingService(provider=provider, preparation_registry=registry, cache=cache)


@lru_cache(maxsize=1)
def get_cv_details_service() -> CvDetailsService:
    """Lazy singleton factory for structured CV details parsing (overrideable in tests)."""
    settings = get_settings()
    config = GeminiCvDetailsConfig(
        model_name=settings.gemini_extraction_model_name,
        timeout_seconds=settings.llm_timeout_seconds,
    )
    provider = GeminiCvDetailsProvider(api_key=settings.gemini_api_key, config=config)
    return CvDetailsService(
        provider=provider,
        injection_guard=PromptInjectionGuard(),
        max_input_chars=settings.max_details_input_chars,
    )
