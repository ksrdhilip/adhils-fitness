"""Request bodies. Unknown fields are ignored, so a client can't choose a model or limits by sending them."""
from typing import Annotated, List, Literal, Optional

from pydantic import AfterValidator, BaseModel, ConfigDict, Field, model_validator

SAFE_ID = r"^[A-Za-z0-9_-]{1,80}$"


class NothingToOffer(Exception):
    """No exercise fits the equipment and exclusions."""


def _one_line(value: str) -> str:
    return " ".join("".join(c if c.isprintable() else " " for c in value).split())


def Line(limit: int, least: int = 0):
    return Annotated[str, Field(min_length=least, max_length=limit), AfterValidator(_one_line)]


Id = Annotated[str, Field(pattern=SAFE_ID)]


class AiRequest(BaseModel):
    model_config = ConfigDict(extra="ignore", allow_inf_nan=False)
    consent_external_ai: Optional[bool] = Field(None, description="True only when the user currently allows external AI. Required on /api/v1.")
    request_id: Optional[Id] = Field(None, description="Repeat the same ID when retrying, so one request isn't paid for twice.")
    user_initiated: bool = Field(True, description="False for automatic requests. They stop first when the budget runs low.")


class Message(BaseModel):
    role: Literal["you", "user", "coach", "model", "assistant"]
    text: str = Field(max_length=4000)

    @model_validator(mode="after")
    def shorten(self):
        self.text = self.text.strip()[:1000]
        return self


class ChatRequest(AiRequest):
    message: str = Field(min_length=1, max_length=4000)
    history: List[Message] = Field(default_factory=list, max_length=40, description="Only the last 6 are used.")
    goal_archetype: Line(80) = ""
    equipment: Line(160) = ""

    @model_validator(mode="after")
    def not_blank(self):
        self.message = self.message.strip()
        if not self.message:
            raise ValueError("message is blank")
        return self


class Recovery(BaseModel):
    model_config = ConfigDict(allow_inf_nan=False)
    sleep_hours: Optional[float] = Field(None, ge=0, le=24)
    readiness: Optional[Literal["low", "normal", "high"]] = None
    sore_muscles: List[Line(40)] = Field(default_factory=list, max_length=12)
    days_since_last_workout: Optional[int] = Field(None, ge=0, le=365)


class WorkoutBase(AiRequest):
    archetype: Line(80) = "Athletic Lean"
    equipment: List[Line(60)] = Field(default_factory=list, max_length=20, description="Only what is really available. Nothing is assumed about a gym.")
    excluded: List[Id] = Field(default_factory=list, max_length=200)
    allowed_exercise_ids: Optional[List[Id]] = Field(None, max_length=300, description="The app's own catalog after its own checks. Use it when the app is newer than this service.")
    restrictions: Line(300) = ""
    duration_minutes: Optional[int] = Field(None, ge=5, le=180)
    recovery: Optional[Recovery] = None


class WorkoutRequest(WorkoutBase):
    mode: Literal["full", "daily"] = Field("full", description="daily is a lighter, cheaper suggestion for today")
    focus: Optional[Literal["strength", "cardio", "recovery", "mobility"]] = None
    experience: Optional[Literal["beginner", "intermediate", "advanced"]] = None
    fresh_muscles: List[Line(40)] = Field(default_factory=list, max_length=12)


class PlanItem(BaseModel):
    exerciseId: Id
    targetSets: int = Field(3, ge=1, le=10)
    targetReps: Line(20) = "8-12"
    targetSeconds: Optional[int] = Field(None, ge=1, le=3600)
    restSeconds: int = Field(60, ge=0, le=600)


class AdjustRequest(WorkoutBase):
    plan: List[PlanItem] = Field(min_length=1, max_length=20)
    change: Line(500, 1)


class Remaining(BaseModel):
    model_config = ConfigDict(allow_inf_nan=False)
    kcal: Optional[float] = Field(None, ge=-20000, le=20000)
    protein_g: Optional[float] = Field(None, ge=-2000, le=2000)
    carbs_g: Optional[float] = Field(None, ge=-2000, le=2000)
    fat_g: Optional[float] = Field(None, ge=-2000, le=2000)
    fiber_g: Optional[float] = Field(None, ge=-500, le=500)


class NutritionRequest(AiRequest):
    remaining: Optional[Remaining] = None
    foods: List[Line(60)] = Field(default_factory=list, max_length=20)
    avoid: Line(200) = ""


class Week(BaseModel):
    """Totals only. There is no field for names, notes, photos or single entries."""
    model_config = ConfigDict(allow_inf_nan=False)
    workouts_completed: Optional[int] = Field(None, ge=0, le=50)
    workouts_planned: Optional[int] = Field(None, ge=0, le=50)
    active_minutes: Optional[int] = Field(None, ge=0, le=10080)
    total_sets: Optional[int] = Field(None, ge=0, le=2000)
    volume_change_percent: Optional[float] = Field(None, ge=-100, le=1000)
    weight_change_kg: Optional[float] = Field(None, ge=-20, le=20)
    average_sleep_hours: Optional[float] = Field(None, ge=0, le=24)
    average_kcal: Optional[int] = Field(None, ge=0, le=20000)
    average_protein_g: Optional[float] = Field(None, ge=0, le=1000)
    average_water_ml: Optional[int] = Field(None, ge=0, le=20000)
    average_steps: Optional[int] = Field(None, ge=0, le=200000)
    days_logged: Optional[int] = Field(None, ge=0, le=7)


class ProgressRequest(AiRequest):
    archetype: Line(80) = "Athletic Lean"
    week: Week
    previous_week: Optional[Week] = None

    @model_validator(mode="after")
    def something_to_say(self):
        if not self.week.model_dump(exclude_none=True):
            raise ValueError("week is empty")
        return self


class BarcodeRequest(BaseModel):
    gtin: str = Field(pattern=r"^\d{8,14}$")
