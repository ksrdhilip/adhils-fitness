"""One error shape for every route. Messages are fixed text, so they can never echo what a user sent."""
from typing import Any, Dict, Optional

# code: (HTTP status, retryable, message)
CODES = {
    "AUTHENTICATION_REQUIRED": (401, False, "A valid device access token is required."),
    "ACCESS_DENIED": (403, False, "This device may not use this feature."),
    "CONSENT_REQUIRED": (403, False, "Consent to external AI processing is required for this request."),
    "INVALID_REQUEST": (422, False, "The request is not valid."),
    "NOT_FOUND": (404, False, "There is nothing at this address."),
    "REQUEST_TOO_LARGE": (413, False, "The request is too large."),
    "INVALID_IMAGE": (415, False, "The picture could not be used."),
    "REQUEST_IN_PROGRESS": (409, True, "This request is already being processed."),
    "ATTEMPTS_EXHAUSTED": (409, False, "This request was tried too often. Start a new one."),
    "REQUEST_ID_REUSED": (409, False, "This request ID was already used for something else."),
    "RATE_LIMIT_EXCEEDED": (429, True, "Too many AI requests. Try again later."),
    "MONTHLY_BUDGET_EXCEEDED": (429, False, "The monthly AI budget is used up."),
    "COST_SAVING_MODE": (429, False, "Most of the monthly AI budget is used, so only requests made by the user are answered."),
    "BUDGET_SERVICE_UNAVAILABLE": (503, True, "The AI budget could not be checked, so nothing was sent."),
    "AI_UNAVAILABLE": (503, True, "The AI service is unavailable."),
    "INVALID_AI_RESPONSE": (502, True, "The AI answer was not usable."),
    "PROVIDER_TIMEOUT": (504, True, "The AI took too long to answer."),
}


class ApiError(Exception):
    def __init__(self, code: str, *, retry_after: Optional[int] = None, extra: Optional[Dict[str, Any]] = None, detail: Optional[str] = None):
        super().__init__(code)
        self.code, self.retry_after, self.extra, self.detail = code, retry_after, extra or {}, detail
        self.status = CODES[code][0]

    def body(self, request_id: Optional[str]) -> Dict[str, Any]:
        _, retryable, message = CODES[self.code]
        error = {"code": self.code, "message": message, "retryable": retryable, "request_id": request_id, **self.extra}
        if self.retry_after is not None:
            error["retry_after_seconds"] = self.retry_after
        # "detail" keeps the shape the app already reads from the home backend.
        return {"error": error, "detail": self.detail or self.code}

    def headers(self) -> Dict[str, str]:
        return {} if self.retry_after is None else {"Retry-After": str(self.retry_after)}
