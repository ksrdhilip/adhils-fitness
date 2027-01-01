from fastapi import APIRouter, Depends

from ..authentication import Device
from ..dependencies import Services, device_with, services

router = APIRouter(prefix="/api/v1/ai", tags=["usage"])


@router.get("/usage", summary="Token counts and estimated cost this month, by feature and model")
async def usage(device: Device = Depends(device_with("usage")), s: Services = Depends(services)):
    return await s.budget.usage()


@router.get("/budget", summary="The shared monthly budget")
async def budget(device: Device = Depends(device_with("usage")), s: Services = Depends(services)):
    return await s.budget.budget()
