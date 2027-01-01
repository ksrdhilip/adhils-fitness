"""Durable accounting in Firestore. It holds token counts and amounts, never content or anything about a person."""
from datetime import datetime
from typing import Any, Callable, Optional

from ..services import ledger
from .budget_store import StoreUnavailable

MONTHS, DAYS, REQUESTS = "ai_budget_months", "ai_budget_days", "ai_requests"
TIMEOUT = 5.0


class FirestoreBudgetStore:
    def __init__(self, project: Optional[str] = None, database: str = "(default)", client: Any = None):
        if client is None:
            from google.cloud import firestore
            client = firestore.Client(project=project, database=database)
        self._db = client

    def _ref(self, collection: str, name: str):
        return self._db.collection(collection).document(name)

    def _run(self, work: Callable[[Any], Any]) -> Any:
        from google.cloud import firestore
        try:
            # Firestore retries the function when another request changed the same documents.
            return firestore.transactional(work)(self._db.transaction(max_attempts=8))
        except ledger.LedgerRefusal:
            raise
        except Exception as exc:
            raise StoreUnavailable(type(exc).__name__) from None

    @staticmethod
    def _read(ref, transaction=None) -> Optional[dict]:
        snapshot = ref.get(transaction=transaction, timeout=TIMEOUT)
        return snapshot.to_dict() if snapshot.exists else None

    def reserve(self, r, policy, now, zone):
        period = ledger.period_of(now, zone)
        month_ref, day_ref = self._ref(MONTHS, f"{r.owner}_{period}"), self._ref(DAYS, f"{r.owner}_{ledger.day_of(now, zone)}")
        request_ref = self._ref(REQUESTS, r.key)

        def work(transaction):
            old = self._read(request_ref, transaction)
            month, day = self._read(month_ref, transaction), self._read(day_ref, transaction)
            old_month_ref = None
            if old and old["status"] == "reserved" and now - old["reserved_at"] >= ledger.STALE_AFTER:
                if old["period"] == period:
                    month = ledger.expire_hold(month, old, now)
                else:
                    old_month_ref = self._ref(MONTHS, f"{r.owner}_{old['period']}")
                    old_month = ledger.expire_hold(self._read(old_month_ref, transaction), old, now)
            month, day, entry, reservation = ledger.reserve(month, day, old, r, policy, now, zone)
            if old_month_ref is not None:
                transaction.set(old_month_ref, old_month)
            transaction.set(month_ref, month)
            transaction.set(day_ref, day)
            transaction.set(request_ref, entry)
            return reservation

        return self._run(work)

    def settle(self, owner, reservation, outcome, cost, usage, now):
        month_ref, request_ref = self._ref(MONTHS, f"{owner}_{reservation.period}"), self._ref(REQUESTS, reservation.key)

        def work(transaction):
            request, month = self._read(request_ref, transaction), self._read(month_ref, transaction)
            if request is None or month is None:
                return None
            result = ledger.settle(month, request, reservation, outcome, cost, usage, now)
            if result is None:
                return None
            transaction.set(month_ref, result[0])
            transaction.set(request_ref, result[1])
            return result[0]

        return self._run(work)

    def _get(self, collection: str, name: str) -> Optional[dict]:
        try:
            return self._read(self._ref(collection, name))
        except Exception as exc:
            raise StoreUnavailable(type(exc).__name__) from None

    def month(self, owner, period):
        return self._get(MONTHS, f"{owner}_{period}") or ledger.new_month(owner, period)

    def day(self, owner, day):
        return self._get(DAYS, f"{owner}_{day}") or {"total": 0, "by_operation": {}}

    def ping(self):
        self._get(MONTHS, "readiness")
