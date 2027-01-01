"""The path every AI request takes: limits, duplicate check, reservation, Gemini, settlement, validation."""
import asyncio
import json
import logging
import random
import time
import uuid
from dataclasses import dataclass, replace
from typing import Any, Callable, Dict, Optional, Tuple

from ..authentication import Device
from ..config import Settings
from ..errors import ApiError
from ..logs import event
from . import model_router
from .budget_service import BudgetService
from .gemini_service import Provider, ProviderCall, ProviderError
from .rate_limiter import RateLimiter
from .request_deduplication import Deduplicator, RequestIdReused, opaque_key


TOTAL_SECONDS = 80  # Cloud Run ends a request after 90
LEAST_SECONDS = 12  # Gemini refuses shorter deadlines


class InvalidAnswer(ValueError):
    """The model's answer can't be used. It was still paid for."""


@dataclass(frozen=True)
class Job:
    operation: str
    system: str
    turns: Tuple[Tuple[str, str], ...]
    parse: Callable[[Any], Dict[str, Any]]  # receives decoded JSON, or text when there is no schema
    schema: Optional[Dict[str, Any]] = None
    images: Tuple[bytes, ...] = ()
    request_id: Optional[str] = None
    user_initiated: bool = True
    complex_request: bool = False
    keep: Callable[[Dict[str, Any]], bool] = lambda answer: True


class Runner:
    def __init__(self, settings: Settings, budget: BudgetService, provider: Optional[Provider], limiter: RateLimiter, dedupe: Deduplicator):
        self._s, self._budget, self._provider, self._limiter, self._dedupe = settings, budget, provider, limiter, dedupe

    @property
    def available(self) -> bool:
        return self._provider is not None and self._s.paid_tier_confirmed and all(self._budget.priced(o.model) for o in self._s.operations.values())

    async def run(self, device: Device, job: Job) -> Dict[str, Any]:
        if not self.available:
            raise ApiError("AI_UNAVAILABLE")
        op = model_router.route(self._s, job.operation, job.complex_request)
        request_id = job.request_id or uuid.uuid4().hex
        key = opaque_key(device.id, job.operation, request_id)
        fingerprint = opaque_key(json.dumps(job.turns), *(opaque_key(i.hex()) for i in job.images))

        async def work() -> Dict[str, Any]:
            # Counted here, so asking again for an answer that is already on its way costs nothing.
            wait = self._limiter.hit(f"device:{device.id}", self._s.device_per_minute) or self._limiter.hit(f"op:{job.operation}", op.per_minute)
            if wait:
                raise ApiError("RATE_LIMIT_EXCEEDED", retry_after=wait, extra={"limit": "minute"})
            answer = await self._execute(key, op, job)
            return {**answer, "request_id": request_id}

        try:
            return await self._dedupe.run(key, fingerprint, work, job.keep)
        except RequestIdReused:
            raise ApiError("REQUEST_ID_REUSED") from None

    async def _execute(self, key: str, op, job: Job) -> Dict[str, Any]:
        deadline = time.monotonic() + TOTAL_SECONDS
        call = ProviderCall(op.model, job.system, job.turns, op.thinking, op.max_output_tokens, op.timeout_seconds, job.schema, job.images)
        reservation = await self._budget.reserve(key, op, call.max_input_tokens, job.user_initiated)
        started = time.monotonic()
        # Leaves time to settle after a slow reservation.
        call = replace(call, thinking=model_router.for_level(op, reservation.level).thinking, timeout_seconds=min(call.timeout_seconds, deadline - started - 8))
        try:
            result = await self._generate(call, started)
        except ProviderError as exc:
            event("provider_failed", logging.WARNING, operation=op.name, model=op.model, reason=exc.kind, provider_status=exc.status, duration_ms=_ms(started))
            await self._budget.settle(reservation, None, exc.billable)
            raise ApiError("PROVIDER_TIMEOUT" if exc.kind == "timeout" else "AI_UNAVAILABLE", retry_after=None if exc.kind == "rejected" else 15) from None
        except BaseException as exc:
            # Unknown outcome, including shutdown: the money stays counted.
            event("provider_failed", logging.ERROR, operation=op.name, error_type=type(exc).__name__)
            await self._budget.settle(reservation, None, True)
            raise
        # A slow store doesn't hold back the answer; settling goes on, and until then the hold counts.
        settling = asyncio.ensure_future(self._budget.settle(reservation, result.usage, True))
        done, _ = await asyncio.wait({settling}, timeout=max(1.0, deadline - time.monotonic()))
        budget = settling.result() if done else None
        event("provider_answered", operation=op.name, model=op.model, duration_ms=_ms(started), level=reservation.level)
        try:
            if not result.text or not result.complete:
                raise InvalidAnswer("incomplete")
            answer = job.parse(json.loads(result.text) if job.schema else result.text)
        except (InvalidAnswer, ValueError, TypeError, KeyError, AttributeError, RecursionError):
            event("answer_invalid", logging.WARNING, operation=op.name, model=op.model)
            raise ApiError("INVALID_AI_RESPONSE") from None
        return {**answer, "model": op.model, **({"budget": budget} if budget else {})}

    async def _generate(self, call: ProviderCall, started: float):
        """Repeats only failures that Google doesn't bill, with a growing pause, inside the same time limit."""
        for attempt in range(self._s.provider_retries + 1):
            left = call.timeout_seconds - (time.monotonic() - started)
            try:
                return await self._provider.generate(replace(call, timeout_seconds=max(1.0, left)))
            except ProviderError as exc:
                pause = (2 ** attempt) + random.uniform(0, 0.5)
                if exc.billable or exc.kind == "rejected" or attempt == self._s.provider_retries or left - pause < LEAST_SECONDS:
                    raise
                await asyncio.sleep(pause)


def _ms(started: float) -> int:
    return int((time.monotonic() - started) * 1000)
