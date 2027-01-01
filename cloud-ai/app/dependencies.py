"""Objects shared by the routes, created once per process."""
from dataclasses import dataclass
from typing import Optional

from fastapi import Request

from .authentication import Authenticator, Device
from .config import Settings
from .errors import ApiError
from .providers.budget_store import BudgetStore, MemoryBudgetStore
from .services.budget_service import BudgetService
from .services.gemini_service import GeminiProvider, Provider
from .services.pricing import PriceBook
from .services.rate_limiter import RateLimiter
from .services.request_deduplication import Deduplicator
from .services.runner import Runner


@dataclass
class Services:
    settings: Settings
    auth: Authenticator
    budget: BudgetService
    runner: Runner


class LazyFirestoreStore:
    """Connects on first use, so a health check on a cold instance answers at once."""
    def __init__(self, settings: Settings):
        self._settings, self._store = settings, None

    def __getattr__(self, name: str):
        if name.startswith("_"):
            raise AttributeError(name)

        def call(*args):
            if self._store is None:
                from .providers.budget_store import StoreUnavailable
                try:
                    from .providers.firestore_budget_store import FirestoreBudgetStore
                    self._store = FirestoreBudgetStore(self._settings.gcp_project, self._settings.firestore_database)
                except Exception as exc:
                    raise StoreUnavailable(type(exc).__name__) from None
            return getattr(self._store, name)(*args)
        return call


def build_services(settings: Settings, store: Optional[BudgetStore] = None, provider: Optional[Provider] = None, prices: Optional[PriceBook] = None,
                   clock=None, limiter: Optional[RateLimiter] = None) -> Services:
    if store is None:
        store = MemoryBudgetStore() if settings.budget_store == "memory" else LazyFirestoreStore(settings)
    if provider is None and settings.gemini_api_key:
        provider = GeminiProvider(settings.gemini_api_key)
    budget = BudgetService(settings, store, prices or PriceBook(), **({"clock": clock} if clock else {}))
    return Services(settings, Authenticator(settings), budget, Runner(settings, budget, provider, limiter or RateLimiter(), Deduplicator()))


def services(request: Request) -> Services:
    return request.app.state.services


def device_with(scope: str):
    def check(request: Request) -> Device:
        device: Device = request.scope["adhils.device"]  # set by the middleware, before the body is read
        if scope not in device.scopes:
            raise ApiError("ACCESS_DENIED")
        return device
    return check


def require_consent(given: Optional[bool]) -> None:
    """Checked on every request, so withdrawing consent works at once. The service never remembers a yes."""
    if given is not True:
        raise ApiError("CONSENT_REQUIRED")
