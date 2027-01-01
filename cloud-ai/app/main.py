"""ADhils Fitness cloud AI service. It keeps no user data and doesn't know the home server."""
import logging
from typing import Optional

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from starlette.exceptions import HTTPException

from . import logs
from .config import Settings, load_settings
from .dependencies import Services, build_services
from .errors import ApiError
from .middleware import Gate
from .models.requests import NothingToOffer
from .models.responses import ErrorAnswer
from .routes import coach, compat, food, health, nutrition, progress, usage, workout


def create_app(settings: Optional[Settings] = None, services: Optional[Services] = None) -> FastAPI:
    logs.configure()
    settings = settings or (services.settings if services else load_settings())
    app = FastAPI(title="ADhils Fitness Cloud AI", version="1.0.0", docs_url=None if settings.production else "/docs", redoc_url=None,
                  openapi_url=None if settings.production else "/openapi.json", redirect_slashes=False,
                  responses={c: {"model": ErrorAnswer} for c in (401, 403, 409, 413, 415, 422, 429, 502, 503, 504)})
    app.state.services = services or build_services(settings)

    def answer(request: Request, error: ApiError) -> JSONResponse:
        return JSONResponse(error.body(request.scope.get("adhils.trace")), status_code=error.status, headers=error.headers())

    @app.exception_handler(ApiError)
    async def known(request: Request, exc: ApiError):
        logs.event("request_failed", logging.WARNING, code=exc.code, status=exc.status, request_id=request.scope.get("adhils.trace"))
        return answer(request, exc)

    @app.exception_handler(RequestValidationError)
    async def invalid(request: Request, exc: RequestValidationError):
        # Field positions only: Pydantic's own message would repeat what the user wrote.
        fields = sorted({".".join(str(p) for p in e["loc"][1:3])[:80] for e in exc.errors()})[:10]
        return answer(request, ApiError("INVALID_REQUEST", extra={"fields": fields}))

    @app.exception_handler(NothingToOffer)
    async def nothing(request: Request, exc: NothingToOffer):
        return answer(request, ApiError("INVALID_REQUEST", extra={"fields": ["equipment", "excluded"]}))

    @app.exception_handler(HTTPException)
    async def other(request: Request, exc: HTTPException):
        if request.scope.get("adhils.too_large"):
            return answer(request, ApiError("REQUEST_TOO_LARGE"))
        return answer(request, ApiError("NOT_FOUND" if exc.status_code in (404, 405) else "INVALID_REQUEST"))

    for module in (health, food, coach, workout, nutrition, progress, usage):
        app.include_router(module.router)
    if settings.compat_routes:
        app.include_router(compat.router)
    app.add_middleware(Gate, state=app.state)
    if not app.state.services.runner.available:
        logs.event("ai_not_configured", logging.WARNING)
    return app
