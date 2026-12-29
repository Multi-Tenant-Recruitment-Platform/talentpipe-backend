from google.genai import errors as genai_errors

_RETRYABLE_STATUS_CODES = frozenset({408, 429, 500, 502, 503, 504})


def is_retryable_api_error(exc: genai_errors.APIError) -> bool:
    """Return True only for transient HTTP status codes worth retrying with backoff."""
    status_code = getattr(exc, "code", None)
    return isinstance(status_code, int) and status_code in _RETRYABLE_STATUS_CODES
