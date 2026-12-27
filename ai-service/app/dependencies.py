from functools import lru_cache

from app.config import get_settings
from app.extraction.docx_extractor import DocxExtractor
from app.extraction.extractor import DocumentExtractorFactory
from app.extraction.pdf_extractor import PdfLayoutExtractor
from app.extraction.text_normalizer import CvTextNormalizer
from app.llm.gemini_embedding_provider import GeminiEmbeddingProvider
from app.safety.injection_guard import PromptInjectionGuard
from app.safety.pii_redactor import CvPiiRedactor
from app.services.embedding_service import (
    CvPreparationStrategy,
    EmbeddingPreparationRegistry,
    EmbeddingService,
    JobPreparationStrategy,
)


@lru_cache(maxsize=1)
def get_extractor_factory() -> DocumentExtractorFactory:
    """Lazy singleton factory for Canva/LaTeX/PDF/DOCX document extractors."""
    settings = get_settings()
    normalizer = CvTextNormalizer()
    return DocumentExtractorFactory(
        pdf_extractor=PdfLayoutExtractor(normalizer),
        docx_extractor=DocxExtractor(
            normalizer,
            max_uncompressed_bytes=settings.max_docx_uncompressed_bytes,
        ),
    )


@lru_cache(maxsize=1)
def get_embedding_service() -> EmbeddingService:
    """Lazy singleton factory for embedding generation (overrideable in tests)."""
    settings = get_settings()
    provider = GeminiEmbeddingProvider(
        api_key=settings.gemini_api_key,
        model_name=settings.gemini_embedding_model_name,
        output_dimensions=settings.gemini_embedding_dimensions,
    )
    injection_guard = PromptInjectionGuard()
    registry = EmbeddingPreparationRegistry(
        {
            "cv": CvPreparationStrategy(
                pii_redactor=CvPiiRedactor(),
                injection_guard=injection_guard,
                max_chars=settings.max_embedding_input_chars,
            ),
            "job": JobPreparationStrategy(
                injection_guard=injection_guard,
                max_chars=settings.max_embedding_input_chars,
            ),
        }
    )
    return EmbeddingService(provider=provider, preparation_registry=registry)
