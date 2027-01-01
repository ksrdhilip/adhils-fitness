"""Structured logs with a fixed set of fields. Anything else is dropped, so content can't be logged by accident."""
import json
import logging
import sys
from datetime import datetime, timezone

ALLOWED = {"code", "status", "operation", "model", "request_id", "device", "outcome", "error_type", "duration_ms", "input_tokens", "output_tokens",
           "thought_tokens", "cost_micros", "held_micros", "level", "route", "attempt", "provider_status", "reason", "price_version"}
_logger = logging.getLogger("adhils.ai")


class _Json(logging.Formatter):
    def format(self, record: logging.LogRecord) -> str:
        # Only our own events are written in full. Text from libraries may quote a request, so just its origin is kept.
        if record.name == _logger.name:
            body = {"event": record.getMessage(), **getattr(record, "fields", {})}
        else:
            body = {"event": "library_message", "logger": record.name}
        if record.exc_info and record.exc_info[0]:
            body["error_type"] = record.exc_info[0].__name__
        return json.dumps({"severity": record.levelname, "time": datetime.now(timezone.utc).isoformat(), **body})


def configure() -> None:
    handler = logging.StreamHandler(sys.stdout)
    handler.setFormatter(_Json())
    root = logging.getLogger()
    root.handlers[:] = [handler]
    root.setLevel(logging.WARNING)
    _logger.setLevel(logging.INFO)
    for name in ("uvicorn", "uvicorn.error", "uvicorn.access"):
        log = logging.getLogger(name)
        log.handlers[:] = []
        log.propagate = name != "uvicorn.access"
        log.setLevel(logging.WARNING)


def event(name: str, severity: int = logging.INFO, **fields) -> None:
    _logger.log(severity, name, extra={"fields": {k: v for k, v in fields.items() if k in ALLOWED and v is not None}})
