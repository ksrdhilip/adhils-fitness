"""All settings come from the environment. Nothing here has a secret default."""
import os
import re
from dataclasses import dataclass, field
from decimal import Decimal, InvalidOperation
from typing import Mapping, Optional
from zoneinfo import ZoneInfo

THINKING_LEVELS = ("minimal", "low", "medium", "high")
_PREVIEW = re.compile(r"preview|exp(erimental)?\b|latest", re.I)


class ConfigError(ValueError):
    """The message names the setting, never its value."""


@dataclass(frozen=True)
class OperationSettings:
    """Limits for one kind of AI request. The provider counts thinking inside max_output_tokens."""
    name: str
    model: str
    thinking: str
    max_output_tokens: int
    timeout_seconds: float
    per_minute: int
    per_day: int


# name: (model variable, thinking, output tokens, seconds, per minute, per day)
_OPERATIONS = {
    "food": ("GEMINI_FOOD_MODEL", "low", 6144, 60, 6, 20),
    "label": ("GEMINI_FOOD_MODEL", "low", 2048, 45, 6, 20),
    "chat": ("GEMINI_COACH_MODEL", "minimal", 1024, 30, 8, 40),
    "workout": ("GEMINI_WORKOUT_MODEL", "medium", 6144, 35, 4, 10),
    "daily": ("GEMINI_WORKOUT_MODEL", "low", 4096, 35, 4, 10),
    "adjust": ("GEMINI_WORKOUT_MODEL", "low", 4096, 35, 4, 10),
    "nutrition": ("GEMINI_COACH_MODEL", "low", 3072, 35, 4, 10),
    "progress": ("GEMINI_PROGRESS_MODEL", "medium", 4096, 60, 2, 4),
    "checkin": ("GEMINI_PROGRESS_MODEL", "medium", 4096, 60, 2, 4),
}
OPERATIONS = tuple(_OPERATIONS)


@dataclass(frozen=True)
class Settings:
    environment: str
    gemini_api_key: Optional[str] = field(repr=False)
    paid_tier_confirmed: bool
    operations: Mapping[str, OperationSettings]
    owner_id: str
    tokens_json: Optional[str] = field(repr=False)
    tokens_file: Optional[str]
    budget_micros: int
    reserve_micros: int
    warning_percent: int
    second_warning_percent: int
    budget_enforced: bool
    budget_timezone: ZoneInfo
    budget_store: str
    gcp_project: Optional[str]
    firestore_database: str
    daily_total_limit: int
    device_per_minute: int
    max_attempts_per_request: int
    provider_retries: int
    max_image_bytes: int
    max_json_bytes: int
    compat_routes: bool
    compat_text_consent_implied: bool

    @property
    def production(self) -> bool:
        return self.environment == "production"

    @property
    def spend_limit_micros(self) -> int:
        """New requests stop here, so the safety reserve is never planned for."""
        return self.budget_micros - self.reserve_micros


def usd_to_micros(value: str, name: str) -> int:
    try:
        micros = Decimal(value) * 1_000_000
    except InvalidOperation as exc:
        raise ConfigError(f"{name} is not an amount") from exc
    if not micros.is_finite() or micros < 0 or micros != micros.to_integral_value():
        raise ConfigError(f"{name} is not a valid amount")
    return int(micros)


def load_settings(env: Optional[Mapping[str, str]] = None) -> Settings:
    e = os.environ if env is None else env

    def flag(name: str, default: bool) -> bool:
        raw = e.get(name, "").strip().lower()
        if raw in ("", "true", "false"):
            return default if raw == "" else raw == "true"
        raise ConfigError(f"{name} must be true or false")

    def whole(name: str, default: int, low: int, high: int) -> int:
        raw = e.get(name, "").strip() or str(default)
        if not re.fullmatch(r"\d{1,9}", raw) or not low <= int(raw) <= high:
            raise ConfigError(f"{name} must be from {low} to {high}")
        return int(raw)

    environment = e.get("APP_ENV", "production").strip().lower()
    if environment not in ("production", "development", "test"):
        raise ConfigError("APP_ENV must be production, development or test")

    primary = e.get("GEMINI_PRIMARY_MODEL", "").strip() or "gemini-helium"
    allow_preview = flag("ALLOW_PREVIEW_MODELS", False)
    operations = {}
    for name, (model_var, thinking, tokens, seconds, minute, day) in _OPERATIONS.items():
        up = name.upper()
        model = e.get(model_var, "").strip() or primary
        if not re.fullmatch(r"[a-z0-9.-]{3,60}", model):
            raise ConfigError(f"{model_var} is not a model identifier")
        if _PREVIEW.search(model) and not allow_preview:
            raise ConfigError(f"{model_var} names a preview or moving model")
        level = e.get(f"THINKING_{up}", "").strip().lower() or thinking
        if level not in THINKING_LEVELS:
            raise ConfigError(f"THINKING_{up} must be one of {', '.join(THINKING_LEVELS)}")
        operations[name] = OperationSettings(
            name, model, level, whole(f"MAX_OUTPUT_TOKENS_{up}", tokens, 256, 16384), float(seconds),
            whole(f"RATE_PER_MINUTE_{up}", minute, 1, 60), whole(f"DAILY_LIMIT_{up}", day, 1, 1000))

    budget = usd_to_micros(e.get("AI_MONTHLY_BUDGET_USD", "").strip() or "5.00", "AI_MONTHLY_BUDGET_USD")
    reserve = usd_to_micros(e.get("AI_COST_RESERVE_USD", "").strip() or "0.25", "AI_COST_RESERVE_USD")
    if reserve >= budget:
        raise ConfigError("AI_COST_RESERVE_USD must be smaller than AI_MONTHLY_BUDGET_USD")
    first = whole("AI_WARNING_THRESHOLD_PERCENT", 80, 1, 100)
    second = whole("AI_SECOND_WARNING_PERCENT", 90, 1, 100)
    if second < first:
        raise ConfigError("AI_SECOND_WARNING_PERCENT must not be below AI_WARNING_THRESHOLD_PERCENT")
    enforced = flag("AI_BUDGET_ENFORCEMENT", True)
    store = e.get("BUDGET_STORE", "").strip().lower() or "firestore"
    if store not in ("firestore", "memory"):
        raise ConfigError("BUDGET_STORE must be firestore or memory")
    if environment == "production":
        # A restart would forget spending kept in memory.
        if store != "firestore":
            raise ConfigError("BUDGET_STORE must be firestore in production")
        if not enforced:
            raise ConfigError("AI_BUDGET_ENFORCEMENT cannot be switched off in production")
    try:
        zone = ZoneInfo(e.get("BUDGET_TIMEZONE", "").strip() or "America/Los_Angeles")
    except Exception as exc:
        raise ConfigError("BUDGET_TIMEZONE is not a time zone") from exc
    owner = e.get("SERVICE_OWNER_ID", "").strip() or "owner"
    if not re.fullmatch(r"[a-z0-9-]{1,40}", owner):
        raise ConfigError("SERVICE_OWNER_ID must be an opaque lower-case identifier")

    return Settings(
        environment=environment, gemini_api_key=e.get("GEMINI_API_KEY", "").strip() or None,
        paid_tier_confirmed=flag("GEMINI_PAID_TIER_CONFIRMED", False), operations=operations, owner_id=owner,
        tokens_json=e.get("DEVICE_TOKENS_JSON", "").strip() or None, tokens_file=e.get("DEVICE_TOKENS_FILE", "").strip() or None,
        budget_micros=budget, reserve_micros=reserve, warning_percent=first, second_warning_percent=second,
        budget_enforced=enforced, budget_timezone=zone, budget_store=store,
        gcp_project=e.get("GOOGLE_CLOUD_PROJECT", "").strip() or None,
        firestore_database=e.get("FIRESTORE_DATABASE", "").strip() or "(default)",
        daily_total_limit=whole("DAILY_LIMIT_TOTAL", 60, 1, 5000), device_per_minute=whole("RATE_PER_MINUTE_DEVICE", 20, 1, 600),
        max_attempts_per_request=whole("MAX_ATTEMPTS_PER_REQUEST", 3, 1, 5), provider_retries=whole("PROVIDER_RETRIES", 1, 0, 2),
        max_image_bytes=whole("MAX_IMAGE_BYTES", 10 * 1024 * 1024, 1024, 12 * 1024 * 1024),
        max_json_bytes=whole("MAX_JSON_BYTES", 64 * 1024, 1024, 1024 * 1024),
        compat_routes=flag("COMPAT_ROUTES", True), compat_text_consent_implied=flag("COMPAT_TEXT_CONSENT_IMPLIED", False),
    )
