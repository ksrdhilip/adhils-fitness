from fastapi import APIRouter, Depends

from ..authentication import Device
from ..dependencies import Services, device_with, require_consent, services
from ..models.requests import ChatRequest
from ..models.responses import ChatAnswer, StatusAnswer
from ..services import tasks

router = APIRouter(prefix="/api/v1/ai", tags=["coach"])


async def status_of(s: Services):
    budget = await s.budget.budget()
    ready = s.runner.available
    return {"service": "adhils-ai", "version": 1, "gemini": ready, "photos": ready, "remaining_today": await s.budget.remaining_today(),
            "budget": {k: budget[k] for k in ("level", "percent_used", "resets_at")}}


@router.get("/status", response_model=StatusAnswer, summary="What works right now. Never calls Gemini.")
async def status(device: Device = Depends(device_with("ai")), s: Services = Depends(services)):
    return await status_of(s)


@router.post("/chat", response_model=ChatAnswer, response_model_exclude_unset=True)
async def chat(body: ChatRequest, device: Device = Depends(device_with("ai")), s: Services = Depends(services)):
    require_consent(body.consent_external_ai)
    return await s.runner.run(device, tasks.chat(body))
