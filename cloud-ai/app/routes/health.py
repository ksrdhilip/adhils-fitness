import time

from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse

from ..authentication import AuthUnavailable
from ..errors import ApiError

router = APIRouter(tags=["health"])
_CACHE_SECONDS = 30


@router.get("/health", summary="The process is running. Never touches Google.")
async def health():
    return {"ok": True}


@router.get("/ready", summary="Configuration and the budget store work. Never calls Gemini.")
async def ready(request: Request):
    state = request.app.state
    # Remembered briefly, so strangers calling this can't run up database reads.
    at, answer = getattr(state, "ready_cache", (0.0, None))
    if answer is None or time.monotonic() - at > _CACHE_SECONDS:
        answer = state.services.runner.available
        if answer:
            try:
                state.services.auth.check()
                await state.services.budget.ping()
            except (AuthUnavailable, ApiError):
                answer = False
        state.ready_cache = (time.monotonic(), answer)
    return JSONResponse({"ready": answer}, status_code=200 if answer else 503)
