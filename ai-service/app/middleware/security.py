import hmac
import logging

from fastapi import Header, HTTPException
from starlette.datastructures import Headers
from starlette.responses import JSONResponse
from starlette.types import ASGIApp, Receive, Scope, Send

from app.config import get_settings

logger = logging.getLogger(__name__)

_MULTIPART_OVERHEAD_BYTES = 1024 * 1024
_API_KEY_HEADER = "x-internal-api-key"


class BodySizeLimitMiddleware:
    """Rejects oversized HTTP request bodies before FastAPI buffers multipart uploads to disk."""

    def __init__(self, app: ASGIApp, max_body_bytes: int):
        self._app = app
        self._max_body_bytes = max_body_bytes

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            await self._app(scope, receive, send)
            return

        if self._content_length_exceeds_limit(scope):
            await self._send_payload_too_large(send)
            return

        bytes_received = 0
        limit_exceeded = False

        async def bounded_receive() -> dict:
            nonlocal bytes_received, limit_exceeded
            message = await receive()
            if message["type"] == "http.request":
                bytes_received += len(message.get("body", b""))
                if bytes_received > self._max_body_bytes:
                    limit_exceeded = True
                    return {"type": "http.request", "body": b"", "more_body": False}
            return message

        async def guarded_send(message: dict) -> None:
            if limit_exceeded and message["type"] == "http.response.start":
                await self._send_payload_too_large(send)
                return
            if limit_exceeded:
                return
            await send(message)

        await self._app(scope, bounded_receive, guarded_send)

    def _content_length_exceeds_limit(self, scope: Scope) -> bool:
        raw_length = Headers(scope=scope).get("content-length")
        if raw_length is None:
            return False
        try:
            return int(raw_length) > self._max_body_bytes
        except ValueError:
            return True

    @staticmethod
    async def _send_payload_too_large(send: Send) -> None:
        response = JSONResponse(
            status_code=413,
            content={"detail": "Request body exceeds maximum allowed size."},
        )
        await response(scope={"type": "http"}, receive=_empty_receive, send=send)


async def _empty_receive() -> dict:
    return {"type": "http.request", "body": b"", "more_body": False}


def default_max_request_bytes(max_upload_bytes: int) -> int:
    """Allow small multipart boundary overhead above the raw CV file limit."""
    return max_upload_bytes + _MULTIPART_OVERHEAD_BYTES


async def verify_internal_api_key(
    x_internal_api_key: str | None = Header(default=None, alias=_API_KEY_HEADER),
) -> None:
    """Constant-time shared-secret guard for internal backend-to-AI requests (fail closed)."""
    expected = get_settings().internal_api_key.get_secret_value()
    if not expected:
        logger.error("INTERNAL_API_KEY is not configured; refusing internal API request")
        raise HTTPException(
            status_code=503,
            detail="Internal service authentication is not configured.",
        )
    if not x_internal_api_key or not hmac.compare_digest(x_internal_api_key, expected):
        raise HTTPException(status_code=401, detail="Unauthorized")
