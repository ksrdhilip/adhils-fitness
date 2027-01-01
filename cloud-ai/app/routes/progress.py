from fastapi import APIRouter, Depends

from ..authentication import Device
from ..dependencies import Services, device_with, require_consent, services
from ..models.requests import ProgressRequest
from ..models.responses import ProgressAnswer
from ..services import tasks

router = APIRouter(prefix="/api/v1/ai", tags=["progress"])


@router.post("/progress-analysis", response_model=ProgressAnswer, response_model_exclude_unset=True)
async def progress_analysis(body: ProgressRequest, device: Device = Depends(device_with("ai")), s: Services = Depends(services)):
    require_consent(body.consent_external_ai)
    return await s.runner.run(device, tasks.progress(body))
