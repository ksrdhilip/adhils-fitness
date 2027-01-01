import json
import re
from pathlib import Path

from app.config import load_settings
from app.errors import CODES
from app.services.pricing import PriceBook
from tools import cost_simulation, export_openapi

ROOT = Path(__file__).resolve().parents[2]


def test_openapi_document_is_current():
    assert export_openapi.TARGET.read_text(encoding="utf-8") == export_openapi.document()


def test_every_error_code_is_documented():
    text = (ROOT / "docs/API_CONTRACT.md").read_text()
    for code, (status, _, _) in CODES.items():
        assert re.search(rf"\| `{code}` \| {status} \|", text), code


def test_cost_table_is_current():
    text = (ROOT / "docs/COST_ESTIMATE.md").read_text()
    totals = [sum(r["total"] for r in rows.values()) for rows in cost_simulation.simulate().values()]
    assert re.findall(r"\| \*\*(\d\.\d\d)\*\* \|", text) == [f"{t / 1_000_000:.2f}" for t in totals]
    assert totals[1] < load_settings({}).spend_limit_micros < totals[2]


def test_cloud_run_settings():
    text = (ROOT / "deployment/cloud-run.yaml").read_text()
    for wanted in ('minScale: "0"', 'maxScale: "1"', 'cpu-throttling: "true"', "timeoutSeconds: 90", "memory: 512Mi", 'cpu: "1"', "containerConcurrency: 4"):
        assert wanted in text
    assert "vpc" not in text.lower() and "cloudsql" not in text.lower()


def test_production_settings_in_the_template_are_accepted():
    text = (ROOT / "deployment/cloud-run.yaml").read_text()
    env = dict(re.findall(r'\{name: ([A-Z_]+), value: "?([^"}]+)"?\}', text))
    env.update(GOOGLE_CLOUD_PROJECT="synthetic", GEMINI_PAID_TIER_CONFIRMED="true")
    settings = load_settings(env)
    assert settings.production and settings.budget_micros == 5_000_000


def test_no_secrets_in_the_directory():
    pattern = re.compile(r"AIza[0-9A-Za-z_-]{30}|-----BEGIN|\"private_key\"")
    for path in ROOT.rglob("*"):
        if path.is_file() and ".venv" not in path.parts and "__pycache__" not in path.parts and path != Path(__file__):
            assert not pattern.search(path.read_text(encoding="utf-8", errors="ignore")), path


def test_exercise_and_price_files():
    exercises = json.loads((ROOT / "app/data/exercises.json").read_text())
    assert len(exercises) == 74 and all(set(e) <= {"pattern", "needs", "timed", "by_request_only"} for e in exercises.values())
    assert PriceBook().version
