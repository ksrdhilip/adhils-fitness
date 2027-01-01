"""The accounting rules, as plain functions over documents. A store only has to run them inside a transaction.

Month document: spent + uncertain + reserved = committed. A request may start only while
committed + its maximum cost stays within the spending limit.

- reserved:  held for a request that hasn't been settled. If the instance dies, the hold simply stays.
- uncertain: the outcome is unknown (timeout, lost connection), so the whole hold is kept as if it were spent.
- spent:     calculated from the usage the provider reported.
"""
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from typing import Any, Dict, Optional, Tuple
from zoneinfo import ZoneInfo

from .pricing import Price, Usage

Doc = Dict[str, Any]
STALE_AFTER = timedelta(seconds=150)  # longer than any request can run
REQUEST_RETENTION = timedelta(days=62)


class LedgerRefusal(Exception):
    """Nothing was reserved. `reason` is budget, saving, daily, in_progress or attempts."""
    def __init__(self, reason: str, month: Optional[Doc] = None, retry_after: Optional[int] = None):
        super().__init__(reason)
        self.reason, self.month, self.retry_after = reason, month, retry_after


@dataclass(frozen=True)
class Policy:
    budget_micros: int
    limit_micros: int
    warning_percent: int
    second_warning_percent: int
    enforced: bool
    daily_total_limit: int
    max_attempts: int


@dataclass(frozen=True)
class ReservationRequest:
    key: str
    owner: str
    operation: str
    model: str
    price: Price
    max_cost_micros: int
    daily_limit: int
    user_initiated: bool


@dataclass(frozen=True)
class Reservation:
    key: str
    attempt: int
    period: str
    operation: str
    model: str
    price: Price
    held_micros: int
    level: str


def period_of(now: datetime, zone: ZoneInfo) -> str:
    return now.astimezone(zone).strftime("%Y-%m")


def day_of(now: datetime, zone: ZoneInfo) -> str:
    return now.astimezone(zone).strftime("%Y-%m-%d")


def next_reset(now: datetime, zone: ZoneInfo) -> datetime:
    local = now.astimezone(zone)
    year, month = (local.year + 1, 1) if local.month == 12 else (local.year, local.month + 1)
    return datetime(year, month, 1, tzinfo=zone)


def new_month(owner: str, period: str) -> Doc:
    return {"owner": owner, "period": period, "spent_micros": 0, "uncertain_micros": 0, "reserved_micros": 0,
            "requests": 0, "by_operation": {}, "by_model": {}}


def committed(month: Doc) -> int:
    return month["spent_micros"] + month["uncertain_micros"] + month["reserved_micros"]


def level(month: Doc, policy: Policy) -> str:
    used = committed(month)
    if used >= policy.limit_micros:
        return "exhausted"
    if used * 100 >= policy.budget_micros * policy.second_warning_percent:
        return "saving"
    if used * 100 >= policy.budget_micros * policy.warning_percent:
        return "warning"
    return "normal"


def reserve(month: Optional[Doc], day: Optional[Doc], request: Optional[Doc], r: ReservationRequest, policy: Policy,
            now: datetime, zone: ZoneInfo) -> Tuple[Doc, Doc, Doc, Reservation]:
    """Returns the three documents to write. `request` may belong to an earlier month; see `expire_hold`."""
    period = period_of(now, zone)
    month = _copy(month) if month else new_month(r.owner, period)
    day = _copy(day) if day else {"owner": r.owner, "day": day_of(now, zone), "total": 0, "by_operation": {}, "expire_at": now + timedelta(days=3)}
    attempt = 1
    if request:
        if request["status"] == "reserved" and now - request["reserved_at"] < STALE_AFTER:
            raise LedgerRefusal("in_progress", month, 5)
        attempt = request["attempt"] + 1
        if attempt > policy.max_attempts:
            raise LedgerRefusal("attempts", month)

    current = level(month, policy)
    if policy.enforced:
        if committed(month) + r.max_cost_micros > policy.limit_micros:
            raise LedgerRefusal("budget", month)
        if current == "saving" and not r.user_initiated:
            raise LedgerRefusal("saving", month)
    if day["total"] >= policy.daily_total_limit or day["by_operation"].get(r.operation, 0) >= r.daily_limit:
        raise LedgerRefusal("daily", month, _until_tomorrow(now, zone))

    month["reserved_micros"] += r.max_cost_micros
    month["requests"] += 1
    month["updated_at"] = now
    day["total"] += 1
    day["by_operation"][r.operation] = day["by_operation"].get(r.operation, 0) + 1
    entry = {"owner": r.owner, "period": period, "operation": r.operation, "model": r.model, "status": "reserved", "attempt": attempt,
             "reserved_micros": r.max_cost_micros, "cost_micros": 0, "price_version": r.price.version, "input_tokens": 0, "output_tokens": 0,
             "thought_tokens": 0, "reserved_at": now, "settled_at": None, "expire_at": now + REQUEST_RETENTION}
    return month, day, entry, Reservation(r.key, attempt, period, r.operation, r.model, r.price, r.max_cost_micros, current)


def expire_hold(month: Doc, request: Doc, now: datetime) -> Doc:
    """An abandoned hold becomes uncertain spending in the month it was made. The total doesn't change."""
    month = _copy(month)
    month["reserved_micros"] -= request["reserved_micros"]
    month["uncertain_micros"] += request["reserved_micros"]
    _tally(month, request["operation"], request["model"], request["reserved_micros"], None)
    month["updated_at"] = now
    return month


def settle(month: Doc, request: Doc, reservation: Reservation, outcome: str, cost: int, usage: Optional[Usage], now: datetime) -> Optional[Tuple[Doc, Doc]]:
    """`outcome` is completed, uncertain or released. Returns None when this attempt was already settled or replaced."""
    if request["status"] != "reserved" or request["attempt"] != reservation.attempt:
        return None
    month, request = _copy(month), _copy(request)
    held = request["reserved_micros"]
    month["reserved_micros"] -= held
    if outcome == "completed":
        month["spent_micros"] += cost
    elif outcome == "uncertain":
        cost = held
        month["uncertain_micros"] += held
    elif outcome == "released":
        cost = 0
    else:
        raise ValueError(outcome)
    _tally(month, request["operation"], request["model"], cost, usage)
    month["updated_at"] = now
    request.update(status=outcome, cost_micros=cost, settled_at=now)
    if usage:
        request.update(input_tokens=usage.input_tokens, output_tokens=usage.output_tokens, thought_tokens=usage.thought_tokens)
    return month, request


def _tally(month: Doc, operation: str, model: str, cost: int, usage: Optional[Usage]) -> None:
    for group, name in (("by_operation", operation), ("by_model", model)):
        row = month[group].setdefault(name, {"requests": 0, "cost_micros": 0, "input_tokens": 0, "output_tokens": 0, "thought_tokens": 0})
        row["requests"] += 1
        row["cost_micros"] += cost
        if usage:
            row["input_tokens"] += usage.input_tokens
            row["output_tokens"] += usage.output_tokens
            row["thought_tokens"] += usage.thought_tokens


def _copy(doc: Doc) -> Doc:
    return {k: _copy(v) if isinstance(v, dict) else v for k, v in doc.items()}


def _until_tomorrow(now: datetime, zone: ZoneInfo) -> int:
    local = now.astimezone(zone)
    tomorrow = datetime.combine(local.date() + timedelta(days=1), datetime.min.time(), tzinfo=zone)
    return max(1, int((tomorrow.astimezone(timezone.utc) - now.astimezone(timezone.utc)).total_seconds()))
