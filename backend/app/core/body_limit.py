"""Request-body size limit (TECHNICAL_DESIGN §C2.1: 64 KB).

Pure ASGI middleware that wraps ``receive``. It counts bytes as they arrive, so it
works for chunked requests without ``Content-Length``, and it rejects a declared
oversized ``Content-Length`` on the first read, before any body bytes are consumed.
Endpoints that never read a body (e.g. ``GET /health``) are unaffected.

The rejection is a Starlette ``HTTPException(413)`` raised from ``receive`` while the
route reads its body; FastAPI re-raises HTTP exceptions from body reading, and the
application handler renders the standard envelope (``PAYLOAD_TOO_LARGE``).

Ordering matters: this middleware must sit *inside* the request-ID middleware (a
``BaseHTTPMiddleware``). Outside it, the exception would surface through that
middleware's task group as an ``ExceptionGroup`` and FastAPI would answer 400.

FastAPI's built-in ``max_body_size`` is deliberately not used: for a declared
oversized ``Content-Length`` it replaces every response with a plain-text 413,
bypassing the API error envelope.
"""

from starlette.exceptions import HTTPException
from starlette.types import ASGIApp, Message, Receive, Scope, Send


class RequestBodyTooLarge(HTTPException):
    def __init__(self) -> None:
        super().__init__(status_code=413)


class BodySizeLimitMiddleware:
    def __init__(self, app: ASGIApp, max_bytes: int) -> None:
        self.app = app
        self.max_bytes = max_bytes

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return

        declared = None
        for name, value in scope.get("headers", []):
            if name == b"content-length":
                try:
                    declared = int(value)
                except ValueError:
                    declared = None
                break
        declared_too_large = declared is not None and declared > self.max_bytes
        received = 0

        async def limited_receive() -> Message:
            nonlocal received
            if declared_too_large:
                raise RequestBodyTooLarge()
            message = await receive()
            if message["type"] == "http.request":
                received += len(message.get("body", b""))
                if received > self.max_bytes:
                    raise RequestBodyTooLarge()
            return message

        await self.app(scope, limited_receive, send)
