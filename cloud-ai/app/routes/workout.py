from fastapi import APIRouter, Depends

from ..authentication import Device
from ..dependencies import Services, device_with, require_consent, services
from ..models.requests import AdjustRequest, WorkoutRequest
from ..models.responses import AdjustAnswer, WorkoutAnswer
from ..services import tasks

router = APIRouter(prefix="/api/v1/ai", tags=["workout"])


@router.post("/generate-workout", response_model=WorkoutAnswer, response_model_exclude_unset=True)
async def generate_workout(body: WorkoutRequest, device: Device = Depends(device_with("ai")), s: Services = Depends(services)):
    require_consent(body.consent_external_ai)
    return await s.runner.run(device, tasks.workout(body))


@router.post("/adjust-workout", response_model=AdjustAnswer, response_model_exclude_unset=True)
async def adjust_workout(body: AdjustRequest, device: Device = Depends(device_with("ai")), s: Services = Depends(services)):
    require_consent(body.consent_external_ai)
    return await s.runner.run(device, tasks.adjust(body))
