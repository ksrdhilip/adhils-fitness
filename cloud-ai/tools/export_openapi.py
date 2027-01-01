"""Writes docs/openapi.json. Run after changing a route: python -m tools.export_openapi"""
import json
from pathlib import Path

from app.config import load_settings
from app.main import create_app

TARGET = Path(__file__).resolve().parents[1] / "docs" / "openapi.json"


def document() -> str:
    spec = create_app(load_settings({"APP_ENV": "test", "BUDGET_STORE": "memory"})).openapi()
    spec["components"]["securitySchemes"] = {"device": {"type": "http", "scheme": "bearer", "description": "Access token issued for one device"}}
    spec["security"] = [{"device": []}]
    for path in ("/health", "/ready"):
        spec["paths"][path]["get"]["security"] = []
    return json.dumps(spec, indent=1, ensure_ascii=False) + "\n"


if __name__ == "__main__":
    TARGET.write_text(document(), encoding="utf-8")
