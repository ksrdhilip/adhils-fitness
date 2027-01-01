"""Response shapes for the OpenAPI document. The validators in services build the values."""
from typing import Any, Dict, List, Literal, Optional

from pydantic import BaseModel, ConfigDict


class BudgetState(BaseModel):
    level: Literal["normal", "warning", "saving", "exhausted"]
    percent_used: int
    resets_at: str


class Answer(BaseModel):
    model_config = ConfigDict(protected_namespaces=())
    request_id: str
    model: str
    budget: Optional[BudgetState] = None


class FoodItem(BaseModel):
    name: str
    portion: str
    kcal: int
    kcal_low: int
    kcal_high: int
    quantity: Optional[float] = None
    unit: Optional[str] = None
    grams: Optional[float] = None
    grams_low: Optional[float] = None
    grams_high: Optional[float] = None
    preparation: Optional[str] = None
    matches: List[str]
    portion_uncertainty: Optional[str] = None
    ingredient_uncertainty: Optional[str] = None
    protein_g: Optional[float] = None
    carbs_g: Optional[float] = None
    fat_g: Optional[float] = None
    fiber_g: Optional[float] = None
    sugar_g: Optional[float] = None
    sodium_mg: Optional[float] = None
    nutrients_dropped: bool


class FoodAnswer(Answer):
    """Only `status` "estimated" has values. The others carry `code`: NO_FOOD_DETECTED or NO_RELIABLE_ESTIMATE."""
    status: Literal["estimated", "no_food", "unclear", "no_estimate"]
    code: Optional[str] = None
    v: Optional[int] = None
    name: Optional[str] = None
    portion: Optional[str] = None
    kcal: Optional[int] = None
    kcal_low: Optional[int] = None
    kcal_high: Optional[int] = None
    protein_g: Optional[float] = None
    carbs_g: Optional[float] = None
    fat_g: Optional[float] = None
    fiber_g: Optional[float] = None
    sugar_g: Optional[float] = None
    sodium_mg: Optional[float] = None
    items: Optional[List[FoodItem]] = None
    data_source: Optional[Literal["ai_estimate"]] = None
    verified: Optional[Literal[False]] = None


class ChatAnswer(Answer):
    reply: str
    source: Literal["gemini"]


class PlannedItem(BaseModel):
    exerciseId: str
    targetSets: int
    targetReps: str
    targetSeconds: Optional[int]
    restSeconds: int
    coachingCue: str


class Activity(BaseModel):
    name: str
    minutes: int
    intensity: Literal["easy", "moderate"]


class WorkoutAnswer(Answer):
    title: str
    archetype_focus: str
    explanation: str
    plan: List[PlannedItem]
    activities: List[Activity]
    estimated_minutes: int
    source: Literal["gemini"]


class AdjustAnswer(WorkoutAnswer):
    added: List[str]
    removed: List[str]


class IdeaItem(BaseModel):
    name: str
    grams: float


class Idea(BaseModel):
    title: str
    why: str
    items: List[IdeaItem]


class NutritionAnswer(Answer):
    status: Literal["ok"]
    suggestions: List[Idea]
    avoid_checked: List[str]
    source: Literal["gemini"]


class ProgressAnswer(Answer):
    status: Literal["ok"]
    summary: str
    wins: List[str]
    focus: List[str]
    next_steps: List[str]
    source: Literal["gemini"]


class StatusAnswer(BaseModel):
    service: Literal["adhils-ai"]
    version: int
    gemini: bool
    photos: bool
    remaining_today: int
    budget: BudgetState


class ErrorBody(BaseModel):
    model_config = ConfigDict(extra="allow")
    code: str
    message: str
    retryable: bool
    request_id: Optional[str] = None
    retry_after_seconds: Optional[int] = None


class ErrorAnswer(BaseModel):
    error: ErrorBody
    detail: str


JsonDict = Dict[str, Any]
