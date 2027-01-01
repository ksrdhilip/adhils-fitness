# ADhils Fitness cloud AI

A small FastAPI service for Google Cloud Run that answers the app's AI requests through Gemini. It works from any internet
connection, doesn't know the home server, keeps no user data, and stops itself before a shared USD 5 monthly budget is used up.

**Status:** implemented and tested with mocked services. Never deployed, and never run against real Gemini or Firestore.

```bash
cd cloud-ai
```
```bash
python3.12 -m venv .venv && .venv/bin/pip install -r requirements-dev.txt
```
```bash
.venv/bin/python -m pytest
```

Tests block all network access. To look around locally, set `APP_ENV=development BUDGET_STORE=memory` and run
`.venv/bin/uvicorn app.main:create_app --factory --port 18990`; `/docs` is available outside production.

| Read | For |
|---|---|
| [docs/SESSION_1_HANDOFF.md](docs/SESSION_1_HANDOFF.md) | connecting the app (start here for integration) |
| [docs/API_CONTRACT.md](docs/API_CONTRACT.md), [docs/openapi.json](docs/openapi.json) | routes, examples, errors |
| [docs/MOBILE_INTEGRATION.md](docs/MOBILE_INTEGRATION.md) | states, retries, offline behaviour, display |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | how it works, and the budget rules |
| [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md) | setup, deploy, rollback, monitoring, troubleshooting |
| [docs/SECURITY.md](docs/SECURITY.md) | authentication, privacy, Google's terms |
| [docs/COST_ESTIMATE.md](docs/COST_ESTIMATE.md) | monthly cost |

After changing a route run `python -m tools.export_openapi`; a test fails when the document is out of date.
