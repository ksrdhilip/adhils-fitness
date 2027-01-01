"""Runs before routing: request ID, authentication, size limit, safe errors. Bodies are read only after authentication."""
import asyncio
import json
import logging
import time
import uuid

from .authentication import AuthUnavailable
from .errors import ApiError
from .logs import event

PUBLIC = {"/health", "/ready"}


class Gate:
    def __init__(self, app, state):
        self.app, self.state = app, state

    async def __call__(self, scope, receive, send):
        if scope["type"] != "http":
            return await self.app(scope, receive, send)
        trace, started, status, began = uuid.uuid4().hex, time.monotonic(), 500, False
        scope["adhils.trace"] = trace

        async def reply(message):
            nonlocal status, began
            if message["type"] == "http.response.start":
                began, status = True, message["status"]
                message["headers"] = [*message.get("headers", []), (b"x-request-id", trace.encode()), (b"cache-control", b"no-store"),
                                      (b"x-content-type-options", b"nosniff"), (b"strict-transport-security", b"max-age=31536000")]
            await send(message)

        async def fail(error: ApiError):
            body = json.dumps(error.body(trace)).encode()
            headers = [(b"content-type", b"application/json"), (b"content-length", str(len(body)).encode())]
            headers += [(k.lower().encode(), v.encode()) for k, v in error.headers().items()]
            if error.status == 401:
                headers.append((b"www-authenticate", b"Bearer"))
            await reply({"type": "http.response.start", "status": error.status, "headers": headers})
            await reply({"type": "http.response.body", "body": body})

        device = None
        try:
            headers = dict(scope["headers"])
            if scope["path"] not in PUBLIC and not (scope["path"] in ("/docs", "/openapi.json") and not self.state.services.settings.production):
                try:
                    device = await asyncio.to_thread(self.state.services.auth.authenticate, headers.get(b"authorization", b"").decode("latin-1"))
                except AuthUnavailable:
                    event("device_list_unavailable", logging.ERROR)
                    raise ApiError("AI_UNAVAILABLE", retry_after=60) from None
                if device is None:
                    raise ApiError("AUTHENTICATION_REQUIRED")
                scope["adhils.device"] = device
            await self.app(scope, self._limited(headers, scope, receive), reply)
        except ApiError as error:
            if not began:
                await fail(error)
        except Exception as exc:
            # Handled here so no traceback, which could quote a request, reaches the logs.
            event("internal_error", logging.ERROR, error_type=type(exc).__name__)
            if not began:
                await fail(ApiError("AI_UNAVAILABLE", retry_after=30))
        finally:
            if scope["path"] not in PUBLIC:
                route = scope.get("route")
                event("request", route=getattr(route, "path", "unknown"), status=status, device=device.id if device else None, request_id=trace,
                      duration_ms=int((time.monotonic() - started) * 1000))

    def _limited(self, headers, scope, receive):
        settings = self.state.services.settings
        upload = headers.get(b"content-type", b"").lower().startswith(b"multipart/form-data")
        photos = 3 if scope["path"].endswith("/checkin/analyze") else 1
        limit = min(photos * settings.max_image_bytes, 24 * 1024 * 1024) + 65536 if upload else settings.max_json_bytes
        declared = headers.get(b"content-length", b"")
        if declared.isdigit() and int(declared) > limit:
            raise ApiError("REQUEST_TOO_LARGE")
        size = 0

        async def read():
            nonlocal size
            message = await receive()
            size += len(message.get("body", b""))
            if size > limit:
                scope["adhils.too_large"] = True  # FastAPI reports any failure while reading as a plain 400
                raise ApiError("REQUEST_TOO_LARGE")
            return message
        return read
