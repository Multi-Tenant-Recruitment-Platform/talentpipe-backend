import asyncio
import json
from types import SimpleNamespace
from unittest.mock import AsyncMock

import httpx
import pytest
from google.genai import errors as genai_errors

from app.exceptions import DetailsExtractionError
from app.llm.gemini_cv_details_provider import (
    GeminiCvDetailsConfig,
    GeminiCvDetailsProvider,
)


def _attach_fake_client(
    provider: GeminiCvDetailsProvider, generate_mock: AsyncMock
) -> AsyncMock:
    aclose_mock = AsyncMock()
    provider._client = SimpleNamespace(
        aio=SimpleNamespace(
            models=SimpleNamespace(generate_content=generate_mock),
            aclose=aclose_mock,
        )
    )
    return aclose_mock


@pytest.mark.parametrize(
    ("model_name", "timeout_seconds", "max_output_tokens", "message"),
    [
        ("   ", 10.0, 1024, "model_name"),
        ("gemini-2.5-flash", 0.0, 1024, "timeout_seconds"),
        ("gemini-2.5-flash", 10.0, 0, "max_output_tokens"),
    ],
)
def test_config_rejects_invalid_values(
    model_name: str,
    timeout_seconds: float,
    max_output_tokens: int,
    message: str,
):
    with pytest.raises(ValueError, match=message):
        GeminiCvDetailsConfig(
            model_name=model_name,
            timeout_seconds=timeout_seconds,
            max_output_tokens=max_output_tokens,
        )


@pytest.mark.asyncio
async def test_extract_fields_raises_when_api_key_missing():
    provider = GeminiCvDetailsProvider(api_key="")

    with pytest.raises(DetailsExtractionError, match="GEMINI_API_KEY"):
        await provider.extract_fields("Kasun Silva\nkasun@example.com")

    await provider.aclose()


@pytest.mark.asyncio
async def test_extract_fields_parses_structured_json_and_closes_client():
    provider = GeminiCvDetailsProvider(
        api_key="",
        config=GeminiCvDetailsConfig(model_name="gemini-2.5-flash", timeout_seconds=5.0),
    )
    payload = {
        "full_name": "Kasun Silva",
        "email": "kasun@example.com",
        "phone": "+94 77 123 4567",
        "location": "Colombo",
        "summary": "Backend engineer",
        "experience_years": 5,
        "skills": ["Java", "Spring Boot"],
        "experience": [
            {
                "title": "Senior Engineer",
                "company": "Acme",
                "start_date": "2022-01",
                "end_date": "Present",
                "description": "Built APIs",
            }
        ],
        "education": [
            {
                "degree": "BSc",
                "field_of_study": "Computer Science",
                "institution": "University of Moratuwa",
                "graduation_year": 2020,
            }
        ],
        "certifications": ["AWS SAA"],
        "languages": ["English", "Sinhala"],
    }
    generate_mock = AsyncMock(return_value=SimpleNamespace(text=json.dumps(payload)))
    aclose_mock = _attach_fake_client(provider, generate_mock)

    result = await provider.extract_fields("Kasun Silva\nJava")
    await provider.aclose()

    assert provider.model_version() == "gemini-2.5-flash"
    assert result.full_name == "Kasun Silva"
    assert result.email == "kasun@example.com"
    assert result.experience_years == 5
    assert result.skills == ["Java", "Spring Boot"]
    assert result.education[0].institution == "University of Moratuwa"
    call_kwargs = generate_mock.await_args.kwargs
    assert "<candidate_cv>" in call_kwargs["contents"]
    assert call_kwargs["config"].temperature == 0.0
    aclose_mock.assert_awaited_once()


@pytest.mark.asyncio
async def test_extract_fields_enforces_timeout():
    provider = GeminiCvDetailsProvider(
        api_key="",
        config=GeminiCvDetailsConfig(timeout_seconds=0.02),
    )

    async def _slow_generate(**_kwargs):
        await asyncio.sleep(0.2)

    _attach_fake_client(provider, AsyncMock(side_effect=_slow_generate))

    with pytest.raises(DetailsExtractionError, match="TimeoutError"):
        await provider.extract_fields("Kasun Silva")


@pytest.mark.asyncio
@pytest.mark.parametrize(
    "response_obj",
    [
        SimpleNamespace(text=""),
        SimpleNamespace(text=None),
        SimpleNamespace(text="not-json"),
        SimpleNamespace(text='{"experience_years": 999}'),
    ],
)
async def test_extract_fields_rejects_empty_or_invalid_response(response_obj):
    provider = GeminiCvDetailsProvider(api_key="")
    _attach_fake_client(provider, AsyncMock(return_value=response_obj))

    with pytest.raises(DetailsExtractionError):
        await provider.extract_fields("sensitive CV text secret-marker")


@pytest.mark.asyncio
@pytest.mark.parametrize(
    "error",
    [
        genai_errors.APIError(503, {"error": {"message": "service down"}}),
        httpx.ConnectError("refused"),
        httpx.ReadTimeout("slow"),
        OSError("socket reset"),
    ],
)
async def test_extract_fields_wraps_upstream_failures_without_leaking_cv_text(error):
    provider = GeminiCvDetailsProvider(api_key="")
    _attach_fake_client(provider, AsyncMock(side_effect=error))

    with pytest.raises(DetailsExtractionError) as exc_info:
        await provider.extract_fields("private-cv-token-12345")

    assert "private-cv-token-12345" not in str(exc_info.value)
