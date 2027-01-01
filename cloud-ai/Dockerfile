# syntax=docker/dockerfile:1
# Pin the digest before a production build (see docs/DEPLOYMENT.md): FROM python:3.12-slim@sha256:...
FROM python:3.12-slim AS build
WORKDIR /build
COPY requirements.lock .
RUN python -m venv /venv && /venv/bin/pip install --no-cache-dir --no-deps -r requirements.lock && /venv/bin/pip check

FROM python:3.12-slim
ENV PATH=/venv/bin:$PATH PYTHONUNBUFFERED=1 PYTHONDONTWRITEBYTECODE=1 APP_ENV=production PORT=8080
RUN useradd --uid 10001 --no-create-home --shell /usr/sbin/nologin service
COPY --from=build /venv /venv
WORKDIR /srv
COPY app ./app
# Compiled ahead of time, so a cold start doesn't have to.
RUN python -m compileall -q /venv/lib /srv/app
USER 10001
EXPOSE 8080
# One process: the instance has one CPU. The grace period lets running requests settle their cost.
CMD ["sh", "-c", "exec uvicorn app.main:create_app --factory --host 0.0.0.0 --port ${PORT} --workers 1 --no-access-log --no-server-header --timeout-graceful-shutdown 9 --timeout-keep-alive 30"]
