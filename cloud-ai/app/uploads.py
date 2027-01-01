"""Reads multipart forms without writing photos to disk."""
import asyncio
import json
import re
from typing import Dict, List, Tuple

from fastapi import Request
from starlette.datastructures import UploadFile
from starlette.formparsers import MultiPartException, MultiPartParser

from .dependencies import require_consent
from .errors import ApiError
from .models.requests import SAFE_ID
from .services.image_processor import BadImage, clean_photo

# Starlette moves uploads above this size to a temporary file. The request limit is lower, so that never happens.
MultiPartParser.spool_max_size = 32 * 1024 * 1024


def form_schema(photos: Dict[str, bool], extra: Dict[str, dict]) -> dict:
    """OpenAPI description, because the forms are read by hand."""
    properties = {"request_id": {"type": "string", "pattern": SAFE_ID}, "consent_external_ai": {"type": "string", "enum": ["true"]},
                  **{name: {"type": "string", "format": "binary"} for name in photos}, **extra}
    return {"requestBody": {"required": True, "content": {"multipart/form-data": {"schema": {
        "type": "object", "properties": properties, "required": ["request_id", "consent_external_ai", *[n for n, needed in photos.items() if needed]]}}}}}


async def read_form(request: Request, photos: Dict[str, bool], max_side: int = 1024) -> Tuple[Dict[str, str], Dict[str, bytes]]:
    """Consent is checked before a photo is decoded."""
    limit = request.app.state.services.settings.max_image_bytes
    if not request.headers.get("content-type", "").lower().startswith("multipart/form-data"):
        raise ApiError("INVALID_REQUEST")
    try:
        async with request.form(max_files=len(photos), max_fields=12, max_part_size=limit) as form:
            fields = {k: v for k, v in form.multi_items() if isinstance(v, str)}
            require_consent(fields.get("consent_external_ai", "").strip().lower() == "true")
            if not re.fullmatch(SAFE_ID, fields.get("request_id", "")):
                raise ApiError("INVALID_REQUEST")
            pictures = {}
            for name, needed in photos.items():
                upload = form.get(name)
                if not isinstance(upload, UploadFile):
                    if needed:
                        raise ApiError("INVALID_IMAGE")
                    continue
                data = await upload.read(limit + 1)
                if len(data) > limit:
                    raise ApiError("REQUEST_TOO_LARGE")
                try:
                    pictures[name] = await asyncio.to_thread(clean_photo, data, max_side)
                except BadImage:
                    raise ApiError("INVALID_IMAGE") from None
            return fields, pictures
    except ApiError:
        raise
    except MultiPartException:
        raise ApiError("INVALID_REQUEST") from None
    except Exception as exc:
        # Starlette wraps parser errors in its own HTTP exception.
        if getattr(exc, "status_code", None) == 400:
            raise ApiError("INVALID_REQUEST") from None
        raise


def read_hints(raw: str) -> List[str]:
    if not raw:
        return []
    try:
        hints = json.loads(raw)
    except ValueError:
        raise ApiError("INVALID_REQUEST") from None
    if not isinstance(hints, list) or len(hints) > 10 or any(not isinstance(h, str) or len(h) > 60 or re.search(r"[\ud800-\udfff]", h) for h in hints):
        raise ApiError("INVALID_REQUEST")
    return [" ".join(h.split()) for h in hints if h.strip()]
