"""Where accounting lives. Every store runs the same rules from services/ledger.py inside a transaction."""
import threading
from datetime import datetime
from typing import Dict, Optional, Protocol
from zoneinfo import ZoneInfo

from ..services import ledger
from ..services.ledger import Doc, Policy, Reservation, ReservationRequest
from ..services.pricing import Usage


class StoreUnavailable(Exception):
    """The store didn't answer, so spending can't be trusted."""


class BudgetStore(Protocol):
    def reserve(self, r: ReservationRequest, policy: Policy, now: datetime, zone: ZoneInfo) -> Reservation: ...
    def settle(self, owner: str, reservation: Reservation, outcome: str, cost: int, usage: Optional[Usage], now: datetime) -> Optional[Doc]:
        """Returns the updated month, or None when there was nothing left to settle."""
    def month(self, owner: str, period: str) -> Doc: ...
    def day(self, owner: str, day: str) -> Doc: ...
    def ping(self) -> None: ...


class MemoryBudgetStore:
    """For tests and local development only. It forgets everything on restart, so production refuses it."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self.months: Dict[str, Doc] = {}
        self.days: Dict[str, Doc] = {}
        self.requests: Dict[str, Doc] = {}
        self.available = True

    def _check(self) -> None:
        if not self.available:
            raise StoreUnavailable()

    def reserve(self, r, policy, now, zone):
        with self._lock:
            self._check()
            old = self.requests.get(r.key)
            month_key = f"{r.owner}_{ledger.period_of(now, zone)}"
            day_key = f"{r.owner}_{ledger.day_of(now, zone)}"
            months = dict(self.months)
            if old and old["status"] == "reserved" and now - old["reserved_at"] >= ledger.STALE_AFTER:
                old_key = f"{r.owner}_{old['period']}"
                months[old_key] = ledger.expire_hold(months[old_key], old, now)
            month, day, entry, reservation = ledger.reserve(months.get(month_key), self.days.get(day_key), old, r, policy, now, zone)
            months[month_key] = month
            self.months, self.days[day_key], self.requests[r.key] = months, day, entry
            return reservation

    def settle(self, owner, reservation, outcome, cost, usage, now):
        with self._lock:
            self._check()
            key = f"{owner}_{reservation.period}"
            result = ledger.settle(self.months[key], self.requests[reservation.key], reservation, outcome, cost, usage, now)
            if result is None:
                return None
            self.months[key], self.requests[reservation.key] = result
            return ledger._copy(result[0])

    def month(self, owner, period):
        with self._lock:
            self._check()
            return ledger._copy(self.months.get(f"{owner}_{period}") or ledger.new_month(owner, period))

    def day(self, owner, day):
        with self._lock:
            self._check()
            return ledger._copy(self.days.get(f"{owner}_{day}") or {"total": 0, "by_operation": {}})

    def ping(self):
        self._check()
