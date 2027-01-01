"""Decides whether a request may spend money, and records what it cost."""
import asyncio
import logging
from datetime import datetime, timezone
from typing import Any, Callable, Dict, Optional

from ..config import OperationSettings, Settings
from ..errors import ApiError
from ..logs import event
from ..providers.budget_store import BudgetStore, StoreUnavailable
from . import ledger
from .pricing import PriceBook, UnknownPrice, Usage, actual_cost, format_usd, maximum_cost

SETTLE_DELAYS = (0.2, 1.0, 3.0)
STORE_SECONDS = 15


async def _stored(call: Callable, *args) -> Any:
    """If a slow write succeeds after the deadline, the hold simply stays. Settling twice has no effect."""
    try:
        return await asyncio.wait_for(asyncio.to_thread(call, *args), STORE_SECONDS)
    except asyncio.TimeoutError:
        raise StoreUnavailable("deadline") from None


class BudgetService:
    def __init__(self, settings: Settings, store: BudgetStore, prices: PriceBook, clock: Callable[[], datetime] = lambda: datetime.now(timezone.utc)):
        self._s, self._store, self._prices, self._clock = settings, store, prices, clock
        self.policy = ledger.Policy(settings.budget_micros, settings.spend_limit_micros, settings.warning_percent, settings.second_warning_percent,
                                    settings.budget_enforced, settings.daily_total_limit, settings.max_attempts_per_request)

    def priced(self, model: str) -> bool:
        try:
            self._prices.price(model, self._clock().astimezone(self._s.budget_timezone).date())
            return True
        except UnknownPrice:
            return False

    async def reserve(self, key: str, op: OperationSettings, max_input_tokens: int, user_initiated: bool) -> ledger.Reservation:
        now = self._clock()
        try:
            price = self._prices.price(op.model, now.astimezone(self._s.budget_timezone).date())
        except UnknownPrice:
            event("price_unknown", logging.ERROR, model=op.model, operation=op.name)
            raise ApiError("AI_UNAVAILABLE") from None
        request = ledger.ReservationRequest(key, self._s.owner_id, op.name, op.model, price, maximum_cost(price, max_input_tokens, op.max_output_tokens),
                                            op.per_day, user_initiated)
        try:
            return await _stored(self._store.reserve, request, self.policy, now, self._s.budget_timezone)
        except StoreUnavailable as exc:
            event("budget_store_unavailable", logging.ERROR, error_type=str(exc), operation=op.name)
            raise ApiError("BUDGET_SERVICE_UNAVAILABLE", retry_after=30) from None
        except ledger.LedgerRefusal as exc:
            event("request_refused", logging.WARNING, reason=exc.reason, operation=op.name)
            raise self._refusal(exc, now) from None

    def _refusal(self, exc: ledger.LedgerRefusal, now: datetime) -> ApiError:
        if exc.reason in ("budget", "saving"):
            reset = ledger.next_reset(now, self._s.budget_timezone)
            wait = max(1, int(reset.timestamp() - now.timestamp()))
            return ApiError("MONTHLY_BUDGET_EXCEEDED" if exc.reason == "budget" else "COST_SAVING_MODE", retry_after=wait,
                            extra={"resets_at": reset.isoformat(), "budget": self.summary(exc.month, now)})
        if exc.reason == "in_progress":
            return ApiError("REQUEST_IN_PROGRESS", retry_after=exc.retry_after)
        if exc.reason == "attempts":
            return ApiError("ATTEMPTS_EXHAUSTED")
        return ApiError("RATE_LIMIT_EXCEEDED", retry_after=exc.retry_after, extra={"limit": "daily"})

    async def settle(self, reservation: ledger.Reservation, usage: Optional[Usage], billable: bool) -> Optional[Dict[str, Any]]:
        """Never raises. If the store stays unavailable, the hold remains and keeps counting against the budget."""
        if usage is not None:
            outcome, cost = "completed", actual_cost(reservation.price, usage)
            if cost > reservation.held_micros or usage.unexplained_tokens:
                event("unexpected_usage", logging.ERROR, operation=reservation.operation, model=reservation.model, cost_micros=cost, held_micros=reservation.held_micros)
        else:
            outcome, cost = ("uncertain", reservation.held_micros) if billable else ("released", 0)
        for delay in (*SETTLE_DELAYS, None):
            now = self._clock()
            try:
                month = await _stored(self._store.settle, self._s.owner_id, reservation, outcome, cost, usage, now)
                event("request_settled", operation=reservation.operation, model=reservation.model, outcome=outcome, cost_micros=cost, attempt=reservation.attempt,
                      input_tokens=usage.input_tokens if usage else None, output_tokens=usage.output_tokens if usage else None,
                      thought_tokens=usage.thought_tokens if usage else None, price_version=reservation.price.version)
                return self.summary(month, now) if month else None
            except StoreUnavailable as exc:
                if delay is None:
                    event("settlement_failed", logging.ERROR, operation=reservation.operation, held_micros=reservation.held_micros, error_type=str(exc))
                    return None
                await asyncio.sleep(delay)

    def summary(self, month: Dict[str, Any], now: datetime) -> Dict[str, Any]:
        return {"level": ledger.level(month, self.policy), "percent_used": ledger.committed(month) * 100 // self._s.budget_micros,
                "resets_at": ledger.next_reset(now, self._s.budget_timezone).isoformat()}

    async def _read(self, call: Callable, *args) -> Dict[str, Any]:
        try:
            return await _stored(call, *args)
        except StoreUnavailable as exc:
            event("budget_store_unavailable", logging.ERROR, error_type=str(exc))
            raise ApiError("BUDGET_SERVICE_UNAVAILABLE", retry_after=30) from None

    async def budget(self) -> Dict[str, Any]:
        now = self._clock()
        month = await self._read(self._store.month, self._s.owner_id, ledger.period_of(now, self._s.budget_timezone))
        used = ledger.committed(month)
        return {"period": month["period"], **self.summary(month, now), "currency": "USD",
                "budget_usd": format_usd(self._s.budget_micros), "safety_reserve_usd": format_usd(self._s.reserve_micros),
                "spending_limit_usd": format_usd(self._s.spend_limit_micros), "used_usd": format_usd(used),
                "spent_usd": format_usd(month["spent_micros"]), "uncertain_usd": format_usd(month["uncertain_micros"]),
                "reserved_usd": format_usd(month["reserved_micros"]), "remaining_usd": format_usd(max(0, self._s.spend_limit_micros - used)),
                "warning_at_usd": format_usd(self._s.budget_micros * self._s.warning_percent // 100),
                "cost_saving_at_usd": format_usd(self._s.budget_micros * self._s.second_warning_percent // 100),
                "enforced": self._s.budget_enforced, "is_estimate": True}

    async def usage(self) -> Dict[str, Any]:
        now = self._clock()
        month = await self._read(self._store.month, self._s.owner_id, ledger.period_of(now, self._s.budget_timezone))

        def rows(group: Dict[str, Any]) -> Dict[str, Any]:
            return {name: {**{k: v for k, v in row.items() if k != "cost_micros"}, "cost_usd": format_usd(row["cost_micros"])} for name, row in sorted(group.items())}
        return {"period": month["period"], "requests": month["requests"], "cost_usd": format_usd(ledger.committed(month)), "by_operation": rows(month["by_operation"]),
                "by_model": rows(month["by_model"]), "pricing_version": self._prices.version, "is_estimate": True, **self.summary(month, now)}

    async def remaining_today(self) -> int:
        day = await self._read(self._store.day, self._s.owner_id, ledger.day_of(self._clock(), self._s.budget_timezone))
        return max(0, self._s.daily_total_limit - day["total"])

    async def ping(self) -> None:
        await self._read(self._store.ping)
