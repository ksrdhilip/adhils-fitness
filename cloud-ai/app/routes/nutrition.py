from fastapi import APIRouter, Depends

from ..authentication import Device
from ..dependencies import Services, device_with, require_consent, services
from ..models.requests import NutritionRequest
from ..models.responses import NutritionAnswer
from ..services import tasks

router = APIRouter(prefix="/api/v1/ai", tags=["nutrition"])


@router.post("/nutrition-suggestion", response_model=NutritionAnswer, response_model_exclude_unset=True)
async def nutrition_suggestion(body: NutritionRequest, device: Device = Depends(device_with("ai")), s: Services = Depends(services)):
    require_consent(body.consent_external_ai)
    return await s.runner.run(device, tasks.ideas(body))
