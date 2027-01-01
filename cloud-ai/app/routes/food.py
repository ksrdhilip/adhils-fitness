from fastapi import APIRouter, Depends, Request

from ..authentication import Device
from ..dependencies import Services, device_with, services
from ..models.responses import FoodAnswer
from ..services import tasks
from ..uploads import form_schema, read_form, read_hints

router = APIRouter(tags=["food"])
FOOD_FORM = form_schema({"photo": True}, {"hints": {"type": "string", "description": "JSON list of at most 10 dish names"}, "complex_meal": {"type": "string", "enum": ["true", "false"]},
                                          "user_initiated": {"type": "string", "enum": ["true", "false"]}})


async def estimate(request: Request, device: Device, s: Services):
    fields, photos = await read_form(request, {"photo": True})
    job = tasks.food(photos["photo"], fields["request_id"], read_hints(fields.get("hints", "")), fields.get("complex_meal") == "true", fields.get("user_initiated") != "false")
    return await s.runner.run(device, job)


@router.post("/api/v1/food/estimate", response_model=FoodAnswer, response_model_exclude_unset=True, openapi_extra=FOOD_FORM, summary="Estimate one food photo")
async def food_estimate(request: Request, device: Device = Depends(device_with("ai")), s: Services = Depends(services)):
    return await estimate(request, device, s)
