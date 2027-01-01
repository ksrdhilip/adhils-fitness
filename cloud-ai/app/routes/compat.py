"""The /v1 routes that the app's CloudAi client already calls. They share all logic with /api/v1 and differ only in shape."""
from fastapi import APIRouter, Depends, Request

from ..authentication import Device
from ..dependencies import Services, device_with, require_consent, services
from ..errors import ApiError
from ..models.requests import BarcodeRequest, ChatRequest, NutritionRequest, WorkoutRequest
from ..services import tasks
from ..uploads import form_schema, read_form
from .coach import status_of
from .food import FOOD_FORM, estimate

router = APIRouter(prefix="/v1", tags=["app compatibility"])


def _consent(s: Services, given) -> None:
    # The app asks for AI consent but didn't send it with text requests at first. An explicit "no" always counts.
    if given is None and s.settings.compat_text_consent_implied:
        return
    require_consent(given)


async def _run(s: Services, device: Device, job, photos: bool = False):
    if photos and not s.runner.available:
        raise ApiError("AI_UNAVAILABLE", detail="photos_disabled")
    try:
        return await s.runner.run(device, job)
    except ApiError as error:
        if error.code == "REQUEST_IN_PROGRESS":  # the client gives up for good on 409, but tries again after 503
            raise ApiError("AI_UNAVAILABLE", retry_after=error.retry_after) from None
        raise


@router.post("/status")
async def status(device: Device = Depends(device_with("ai")), s: Services = Depends(services)):
    return await status_of(s)


@router.post("/food/analyze", openapi_extra=FOOD_FORM)
async def food(request: Request, device: Device = Depends(device_with("ai")), s: Services = Depends(services)):
    if not s.runner.available:
        raise ApiError("AI_UNAVAILABLE", detail="photos_disabled")
    try:
        return await estimate(request, device, s)
    except ApiError as error:
        if error.code == "REQUEST_IN_PROGRESS":
            raise ApiError("AI_UNAVAILABLE", retry_after=error.retry_after) from None
        raise


@router.post("/label/read", openapi_extra=form_schema({"photo": True}, {}))
async def label(request: Request, device: Device = Depends(device_with("ai")), s: Services = Depends(services)):
    fields, photos = await read_form(request, {"photo": True}, max_side=1536)  # small print
    return await _run(s, device, tasks.label(photos["photo"], fields["request_id"]), photos=True)


@router.post("/checkin/analyze", openapi_extra=form_schema({"front_photo": True, "side_photo": False, "previous_photo": False}, {"archetype": {"type": "string"}}))
async def checkin(request: Request, device: Device = Depends(device_with("ai")), s: Services = Depends(services)):
    fields, photos = await read_form(request, {"front_photo": True, "side_photo": False, "previous_photo": False})
    order = list(photos)
    archetype = " ".join(fields.get("archetype", "").split())[:80] or "Athletic Lean"
    return await _run(s, device, tasks.checkin(fields["request_id"], archetype, [photos[n] for n in order], order), photos=True)


@router.post("/coach/chat")
async def chat(body: ChatRequest, device: Device = Depends(device_with("ai")), s: Services = Depends(services)):
    _consent(s, body.consent_external_ai)
    return await _run(s, device, tasks.chat(body))


@router.post("/coach/workout")
async def workout(body: WorkoutRequest, device: Device = Depends(device_with("ai")), s: Services = Depends(services)):
    _consent(s, body.consent_external_ai)
    return await _run(s, device, tasks.workout(body))


@router.post("/nutrition/suggest")
async def nutrition(body: NutritionRequest, device: Device = Depends(device_with("ai")), s: Services = Depends(services)):
    _consent(s, body.consent_external_ai)
    return await _run(s, device, tasks.ideas(body))


@router.post("/barcode/lookup", summary="Not offered here: it needs a food database, not AI")
async def barcode(body: BarcodeRequest, device: Device = Depends(device_with("ai"))):
    return {"status": "unavailable"}
