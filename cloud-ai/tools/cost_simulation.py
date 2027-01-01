"""Monthly AI cost for synthetic usage. Uses the real prompts and prices; answer lengths are assumptions.

    python -m tools.cost_simulation
"""
from datetime import date

from app.config import load_settings
from app.models import requests as rq
from app.services import tasks
from app.services.gemini_service import ProviderCall
from app.services.pricing import PriceBook, Usage, actual_cost, format_usd, maximum_cost
from app.services.runner import Job

# requests per 30-day month: 3 photos, 5 questions and 1 workout a day, 4 progress reviews a month
BASE = {"food": 90, "chat": 150, "workout": 30, "progress": 4}
# (answer tokens, thinking tokens) per request. Assumptions, to be replaced with /api/v1/ai/usage after the first weeks.
SCENARIOS = {
    "expected": (1.0, {"food": (900, 400), "chat": (130, 50), "workout": (650, 1200), "progress": (250, 900)}),
    "conservative": (1.0, {"food": (1500, 900), "chat": (250, 150), "workout": (900, 2500), "progress": (400, 2000)}),
    "high usage": (2.0, {"food": (1500, 900), "chat": (250, 150), "workout": (900, 2500), "progress": (400, 2000)}),
}


def jobs() -> dict:
    history = [{"role": r, "text": "A typical earlier message of about one hundred and twenty characters, with a question about sets, rest or food."} for r in ("you", "coach") * 3]
    gym = ["Dumbbells", "Bench", "Bands", "Machines"]
    return {"food": tasks.food(b"photo", "x", ["idli", "sambar"], False),
            "chat": tasks.chat(rq.ChatRequest(message="How should I warm up before squats if my hips feel stiff today?", history=history, goal_archetype="Athletic Lean", equipment="Dumbbells, Bench")),
            "workout": tasks.workout(rq.WorkoutRequest(equipment=gym, fresh_muscles=["Chest", "Back"], duration_minutes=45)),
            "progress": tasks.progress(rq.ProgressRequest(week={"workouts_completed": 4, "active_minutes": 200, "average_sleep_hours": 7, "average_protein_g": 90}))}


def input_tokens(job: Job) -> int:
    """About 4 bytes per token for English and JSON, plus 1,120 tokens for each photo at high resolution."""
    text = ProviderCall("", job.system, job.turns, "", 0, 0, job.schema).max_input_tokens - 512
    return text // 4 + 1120 * len(job.images)


def simulate() -> dict:
    settings, price, result = load_settings({"APP_ENV": "test"}), PriceBook().price("gemini-helium", date(2026, 12, 31)), {}
    for scenario, (factor, lengths) in SCENARIOS.items():
        rows = {}
        for name, job in jobs().items():
            each = actual_cost(price, Usage(input_tokens(job), 0, 0, *lengths[name], 0))
            count = int(BASE[name] * factor)
            call = ProviderCall("", job.system, job.turns, "", 0, 0, job.schema, job.images)
            rows[name] = {"count": count, "input": input_tokens(job), "output": sum(lengths[name]), "each": each, "total": each * count,
                          "hold": maximum_cost(price, call.max_input_tokens, settings.operations[name].max_output_tokens)}
        result[scenario] = rows
    return result


def main() -> None:
    for scenario, rows in simulate().items():
        print(f"\n{scenario}\n| Feature | Requests | Input tokens | Output + thinking | Each (USD) | Month (USD) | Held while running |\n|---|---:|---:|---:|---:|---:|---:|")
        for name, r in rows.items():
            print(f"| {name} | {r['count']} | {r['input']} | {r['output']} | {format_usd(r['each'])} | {format_usd(r['total'])} | {format_usd(r['hold'])} |")
        print(f"| **total** | {sum(r['count'] for r in rows.values())} | | | | **{format_usd(sum(r['total'] for r in rows.values()))}** | |")


if __name__ == "__main__":
    main()
