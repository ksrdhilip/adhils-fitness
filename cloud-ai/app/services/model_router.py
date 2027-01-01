"""Picks the model and reasoning level. Clients have no say in either."""
from dataclasses import replace

from ..config import OperationSettings, Settings

_CHEAPER = {"high": "medium", "medium": "low", "low": "minimal", "minimal": "minimal"}


def route(settings: Settings, operation: str, complex_request: bool = False) -> OperationSettings:
    chosen = settings.operations[operation]
    # A crowded plate (a thali, several dishes) may think a little more.
    return replace(chosen, thinking="medium") if complex_request and chosen.thinking == "low" else chosen


def for_level(op: OperationSettings, level: str) -> OperationSettings:
    """Uses less reasoning once most of the budget is gone."""
    return replace(op, thinking=_CHEAPER[op.thinking]) if level == "saving" else op
