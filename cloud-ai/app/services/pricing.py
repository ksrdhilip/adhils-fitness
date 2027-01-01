"""Versioned prices and integer cost arithmetic. Amounts are microdollars; no floating point is used."""
import json
from dataclasses import dataclass
from datetime import date
from pathlib import Path
from typing import Any, Dict, Optional

PRICING_FILE = Path(__file__).resolve().parents[1] / "data" / "pricing.json"
MILLION = 1_000_000


@dataclass(frozen=True)
class Price:
    input: int
    cached_input: int
    output: int
    version: str


@dataclass(frozen=True)
class Usage:
    """What the provider reported. Cached tokens are part of prompt_tokens; thoughts are not part of candidates."""
    prompt_tokens: int = 0
    cached_tokens: int = 0
    tool_tokens: int = 0
    candidate_tokens: int = 0
    thought_tokens: int = 0
    total_tokens: int = 0

    @property
    def input_tokens(self) -> int:
        return self.prompt_tokens + self.tool_tokens

    @property
    def output_tokens(self) -> int:
        return self.candidate_tokens + self.thought_tokens

    @property
    def unexplained_tokens(self) -> int:
        return max(0, self.total_tokens - self.input_tokens - self.output_tokens)


class UnknownPrice(Exception):
    pass


def _cost(tokens: int, per_million: int) -> int:
    return -(-tokens * per_million // MILLION)  # rounded up


class PriceBook:
    def __init__(self, data: Optional[Dict[str, Any]] = None):
        data = data or json.loads(PRICING_FILE.read_text())
        self.version = str(data["version"])
        self._models: Dict[str, list] = {}
        for model, rows in data["models"].items():
            parsed = []
            for row in rows:
                values = [row["input"], row["cached_input"], row["output"]]
                if any(type(v) is not int or v <= 0 for v in values):
                    raise ValueError("Prices must be positive whole microdollars")
                parsed.append((date.fromisoformat(row["from"]), Price(*values, self.version)))
            self._models[model] = sorted(parsed, key=lambda r: r[0])

    def price(self, model: str, on: date) -> Price:
        """A model without a known price is never called."""
        valid = [p for start, p in self._models.get(model, []) if start <= on]
        if not valid:
            raise UnknownPrice(model)
        return valid[-1]


def maximum_cost(price: Price, input_tokens: int, max_output_tokens: int) -> int:
    return _cost(input_tokens, price.input) + _cost(max_output_tokens, price.output)


def actual_cost(price: Price, usage: Usage) -> int:
    cached = min(usage.cached_tokens, usage.prompt_tokens)
    # Tokens the provider counted but didn't explain are charged at the highest rate.
    return (_cost(usage.input_tokens - cached, price.input) + _cost(cached, price.cached_input)
            + _cost(usage.output_tokens + usage.unexplained_tokens, max(price.input, price.output)))


def format_usd(micros: int) -> str:
    sign, micros = ("-", -micros) if micros < 0 else ("", micros)
    return f"{sign}{micros // MILLION}.{micros % MILLION:06d}"
