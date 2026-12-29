from typing import Annotated

from pydantic import BaseModel, Field

from app.models.extraction_response import ExtractionResponse

SkillItem = Annotated[str, Field(max_length=120)]
CertItem = Annotated[str, Field(max_length=150)]
LanguageItem = Annotated[str, Field(max_length=80)]


class CvExperienceEntry(BaseModel):
    """One work experience entry extracted from a CV."""

    title: str | None = Field(default=None, max_length=200)
    company: str | None = Field(default=None, max_length=200)
    start_date: str | None = Field(default=None, max_length=40)
    end_date: str | None = Field(default=None, max_length=40)
    description: str | None = Field(default=None, max_length=1500)


class CvEducationEntry(BaseModel):
    """One education entry extracted from a CV."""

    degree: str | None = Field(default=None, max_length=200)
    field_of_study: str | None = Field(default=None, max_length=200)
    institution: str | None = Field(default=None, max_length=255)
    graduation_year: int | None = Field(default=None, ge=1900, le=2100)


class ExtractedCvFields(BaseModel):
    """Structured CV details returned by Gemini; missing scalars are null and lists empty."""

    full_name: str | None = Field(default=None, max_length=200)
    email: str | None = Field(default=None, max_length=255)
    phone: str | None = Field(default=None, max_length=50)
    location: str | None = Field(default=None, max_length=255)
    summary: str | None = Field(default=None, max_length=2000)
    experience_years: int | None = Field(default=None, ge=0, le=70)
    skills: list[SkillItem] = Field(default_factory=list, max_length=100)
    experience: list[CvExperienceEntry] = Field(default_factory=list, max_length=30)
    education: list[CvEducationEntry] = Field(default_factory=list, max_length=20)
    certifications: list[CertItem] = Field(default_factory=list, max_length=50)
    languages: list[LanguageItem] = Field(default_factory=list, max_length=30)


class CvDetailsResponse(ExtractedCvFields):
    """Top-level response combining document extraction metadata with separate CV fields."""

    char_count: int = Field(..., ge=0)
    page_count: int = Field(..., ge=0)
    format: str
    extractor: str
    extractor_version: str = "v2"
    empty_or_scanned: bool = False
    details_extracted: bool = False
    quality_warnings: list[str] = Field(default_factory=list)
    degraded_pages: list[int] = Field(default_factory=list)
    model_version: str | None = None

    @classmethod
    def from_extraction(
        cls,
        extraction: ExtractionResponse,
        *,
        fields: ExtractedCvFields | None = None,
        model_version: str | None = None,
        empty_or_scanned: bool | None = None,
    ) -> "CvDetailsResponse":
        """Build response from extraction metadata and optional parsed CV fields."""
        parsed = fields.model_dump() if fields is not None else {}
        return cls(
            **parsed,
            char_count=extraction.char_count,
            page_count=extraction.page_count,
            format=extraction.format,
            extractor=extraction.extractor,
            extractor_version=extraction.extractor_version,
            empty_or_scanned=(
                extraction.empty_or_scanned if empty_or_scanned is None else empty_or_scanned
            ),
            details_extracted=fields is not None,
            quality_warnings=list(extraction.quality_warnings),
            degraded_pages=list(extraction.degraded_pages),
            model_version=model_version,
        )
