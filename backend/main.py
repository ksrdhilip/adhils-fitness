import io
import os
import json
import uuid
import hmac
import re
import time
import asyncio
from collections import defaultdict, deque
from PIL import Image, ImageOps, UnidentifiedImageError
from pathlib import Path
from datetime import datetime
from typing import Optional, List, Dict, Any
from fastapi import FastAPI, File, UploadFile, Form, HTTPException, Query, BackgroundTasks, Request
from fastapi.responses import JSONResponse, Response
from fastapi.middleware.cors import CORSMiddleware
from starlette.concurrency import run_in_threadpool
from pydantic import BaseModel, Field, field_validator

from dotenv import load_dotenv

# Load environment variables from .env
load_dotenv()
load_dotenv(os.path.join(os.path.dirname(os.path.abspath(__file__)), ".env"))

from .database import get_connection, init_db
from .services.gemini_service import GeminiCoachService
from .services.faceswap_service import FaceSwapService
from .photo_store import encrypt_photo, read_photo, photo_exists, delete_photo, open_text, seal_text
from .secure_channel import ChannelError, MAX_BODY, SecureSessions, seal_response
from . import sync_store

app = FastAPI(title="ADhils Fitness AI & Personalization Backend", version="1.0.0")

SAFE_ID_RE = re.compile(r"^[a-zA-Z0-9_-]{1,80}$")
_RATE_WINDOW_SECONDS = 60.0
_RATE_MAX_REQUESTS = int(os.environ.get("BACKEND_RATE_LIMIT_PER_MIN", "120"))
_rate_buckets: Dict[str, deque] = defaultdict(deque)
_AI_SEMAPHORE = asyncio.Semaphore(int(os.environ.get("BACKEND_MAX_AI_CONCURRENCY", "2")))


def _validate_user_id(user_id: str) -> str:
    cleaned = (user_id or "").strip()
    if not SAFE_ID_RE.fullmatch(cleaned):
        raise HTTPException(status_code=400, detail="Invalid user_id format")
    return cleaned


def _clean_label(value: Optional[str], max_len: int = 80, default: str = "") -> str:
    raw = (value if value is not None else default).strip()
    cleaned = re.sub(r"[\x00-\x1f\x7f]", "", raw)
    if not cleaned:
        return default
    if len(cleaned) > max_len:
        raise HTTPException(status_code=400, detail=f"Input exceeds maximum length of {max_len}")
    return cleaned


@app.middleware("http")
async def require_backend_key(request: Request, call_next):
    expected = os.environ.get("BACKEND_SECRET_KEY", "")
    if len(expected) < 32:
        return JSONResponse({"detail": "Backend secret is not configured"}, status_code=503)
    # Set only by secure_call below, on requests it has already authenticated. Clients can't set scope values.
    if request.scope.get("adhils_authenticated") is True:
        return await call_next(request)
    # The secure routes authenticate themselves; every other route needs the key directly.
    if request.url.path not in ("/api/v1/secure/hello", "/api/v1/secure/call"):
        supplied = request.headers.get("X-API-Key", "")
        if not hmac.compare_digest(supplied.encode("utf-8"), expected.encode("utf-8")):
            return JSONResponse({"detail": "Unauthorized"}, status_code=401)

    client_ip = request.client.host if request.client else "unknown"
    now = time.monotonic()
    bucket = _rate_buckets[client_ip]
    while bucket and now - bucket[0] > _RATE_WINDOW_SECONDS:
        bucket.popleft()
    if len(bucket) >= _RATE_MAX_REQUESTS:
        return JSONResponse({"detail": "Rate limit exceeded"}, status_code=429)
    bucket.append(now)

    response = await call_next(request)
    response.headers.setdefault("X-Content-Type-Options", "nosniff")
    response.headers.setdefault("X-Frame-Options", "DENY")
    return response

app.add_middleware(
    CORSMiddleware,
    allow_origins=[],
    allow_credentials=False,
    allow_methods=["*"],
    allow_headers=["*"],
)

BACKEND_DIR = os.path.dirname(os.path.abspath(__file__))
UPLOADS_DIR = os.path.join(BACKEND_DIR, "uploads")
GALLERY_DIR = os.path.join(UPLOADS_DIR, "gallery")
SELFIES_DIR = os.path.join(UPLOADS_DIR, "selfies")
AVATARS_DIR = os.path.join(UPLOADS_DIR, "avatars")

for d in [UPLOADS_DIR, GALLERY_DIR, SELFIES_DIR, AVATARS_DIR]:
    os.makedirs(d, mode=0o700, exist_ok=True)
    os.chmod(d, 0o700)

async def save_photo(upload: UploadFile, directory: str) -> tuple[str, str]:
    suffix = Path(upload.filename or "").suffix.lower()
    if suffix not in {".jpg", ".jpeg", ".png", ".webp"} or upload.content_type not in {"image/jpeg", "image/png", "image/webp"}:
        raise HTTPException(status_code=415, detail="Unsupported image format")
    filename = f"{uuid.uuid4().hex}{suffix}"
    path = os.path.join(directory, filename)
    size = 0
    try:
        descriptor = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(descriptor, "wb") as target:
            while chunk := await upload.read(1024 * 1024):
                size += len(chunk)
                if size > 10 * 1024 * 1024:
                    raise HTTPException(status_code=413, detail="Image exceeds 10 MB")
                target.write(chunk)
    except BaseException:
        if os.path.exists(path):
            os.remove(path)
        raise
    try:
        with Image.open(path) as image:
            if image.width * image.height > 25_000_000:
                raise ValueError("Image dimensions exceed limit")
            image.verify()
            detected = image.format
        expected_format = {".jpg": "JPEG", ".jpeg": "JPEG", ".png": "PNG", ".webp": "WEBP"}[suffix]
        if detected != expected_format:
            raise ValueError("Unsupported image data")
    except (UnidentifiedImageError, Image.DecompressionBombError, ValueError, OSError) as exc:
        os.remove(path)
        raise HTTPException(status_code=415, detail="Invalid image data") from exc
    return path, filename

@app.get("/static/{kind}/{filename}")
def authenticated_photo(kind: str, filename: str, user_id: str = Query(...)):
    directories = {"gallery": GALLERY_DIR, "selfies": SELFIES_DIR, "avatars": AVATARS_DIR}
    if kind not in directories or not re.fullmatch(r"[a-f0-9]{32}\.(?:jpg|jpeg|png|webp)", filename):
        raise HTTPException(status_code=404, detail="Photo not found")
    path = Path(directories[kind]) / filename
    if not photo_exists(path):
        raise HTTPException(status_code=404, detail="Photo not found")
    uid = _validate_user_id(user_id)
    if kind != "avatars":  # Generated example images aren't tied to a user.
        conn = get_connection()
        try:
            if kind == "gallery":
                url = f"/static/gallery/{filename}"
                row = conn.execute(
                    "SELECT 1 FROM weekly_checkins WHERE user_id = ? AND (front_photo_url = ? OR side_photo_url = ? OR back_photo_url = ?)",
                    (uid, url, url, url),
                ).fetchone()
                if not row:
                    raise HTTPException(status_code=404, detail="Photo not found")
            elif kind == "selfies":
                row = conn.execute("SELECT selfie_path FROM users WHERE id = ?", (uid,)).fetchone()
                if not row or not row["selfie_path"] or Path(row["selfie_path"]).name != filename:
                    raise HTTPException(status_code=404, detail="Photo not found")
        finally:
            conn.close()
    media_type = {"jpg": "image/jpeg", "jpeg": "image/jpeg", "png": "image/png", "webp": "image/webp"}[path.suffix[1:]]
    return Response(
        content=read_photo(path),
        media_type=media_type,
        headers={
            "Cache-Control": "private, no-store",
            "X-Content-Type-Options": "nosniff",
        },
    )

gemini_service = GeminiCoachService()
faceswap_service = FaceSwapService()

@app.on_event("startup")
def on_startup():
    init_db()
    # Migrate any earlier plaintext uploads without changing their gallery URLs.
    for directory in (GALLERY_DIR, SELFIES_DIR, AVATARS_DIR):
        for path in Path(directory).iterdir():
            if path.is_file() and path.suffix.lower() in {".jpg", ".jpeg", ".png", ".webp"}:
                encrypt_photo(path)

# Request Models
class WorkoutGenerateRequest(BaseModel):
    user_id: str = Field(..., min_length=1, max_length=80)
    archetype: Optional[str] = Field(default="Athletic Lean", max_length=80)
    fresh_muscles: Optional[List[str]] = Field(default_factory=list, max_length=12)
    equipment: Optional[List[str]] = Field(default_factory=list, max_length=20)
    excluded: Optional[List[str]] = Field(default_factory=list, max_length=200)

    @field_validator("user_id")
    @classmethod
    def check_user_id(cls, v: str) -> str:
        if not SAFE_ID_RE.fullmatch(v.strip()):
            raise ValueError("Invalid user_id")
        return v.strip()

class ChatRequest(BaseModel):
    user_id: str = Field(..., min_length=1, max_length=80)
    message: str = Field(..., min_length=1, max_length=4000)
    history: Optional[List[Dict[str, str]]] = Field(default_factory=list, max_length=12)

    @field_validator("user_id")
    @classmethod
    def check_user_id(cls, v: str) -> str:
        if not SAFE_ID_RE.fullmatch(v.strip()):
            raise ValueError("Invalid user_id")
        return v.strip()

class GoalArchetypeRequest(BaseModel):
    user_id: str = Field(..., min_length=1, max_length=80)
    archetype: str = Field(..., min_length=1, max_length=80)

    @field_validator("user_id")
    @classmethod
    def check_user_id(cls, v: str) -> str:
        if not SAFE_ID_RE.fullmatch(v.strip()):
            raise ValueError("Invalid user_id")
        return v.strip()

# 0. Secure channel used by the app
_sessions = SecureSessions()
_SECURE_PATHS = re.compile(r"^(/health|/static/[a-z]+/[a-f0-9]{32}\.[a-z]+|/api/v1/(?!secure/)[A-Za-z0-9/_-]+)$")


@app.post("/api/v1/secure/hello")
async def secure_hello(request: Request):
    raw = await request.body()
    if len(raw) > 512:
        raise HTTPException(status_code=413, detail="Challenge is too large")
    conn = get_connection()
    try:
        identity = sync_store.server_id(conn)
    finally:
        conn.close()
    try:
        return _sessions.hello(os.environ["BACKEND_SECRET_KEY"], identity, json.loads(raw)["client_nonce"])
    except (ChannelError, ValueError, KeyError, TypeError) as exc:
        raise HTTPException(status_code=400, detail="Invalid challenge") from exc


@app.post("/api/v1/secure/call")
async def secure_call(request: Request):
    sealed = bytearray()
    async for chunk in request.stream():
        sealed += chunk
        if len(sealed) > MAX_BODY:
            raise HTTPException(status_code=413, detail="Request is too large")
    try:
        head, body, keys = await run_in_threadpool(_sessions.unseal, request.headers.get("X-Secure-Session"), bytes(sealed))
        method, target, content_type = str(head["method"]), str(head["path"]), str(head["content_type"])
    except (ChannelError, ValueError, KeyError, TypeError) as exc:
        raise HTTPException(status_code=401, detail="Unauthorized") from exc
    if method not in ("GET", "POST", "DELETE") or not _SECURE_PATHS.fullmatch(target):
        reply = (404, "application/json", b'{"detail":"Not found"}')
    else:
        reply = await _call_route(method, target, content_type, body)
    return Response(content=await run_in_threadpool(seal_response, keys, *reply), media_type="application/octet-stream",
                    headers={"Cache-Control": "no-store"})


async def _call_route(method: str, path: str, content_type: str, body: bytes) -> tuple[int, str, bytes]:
    """Runs an authenticated request through the normal routes inside this process."""
    scope = {
        "type": "http", "asgi": {"version": "3.0"}, "http_version": "1.1", "method": method, "scheme": "http",
        "path": path, "raw_path": path.encode(), "query_string": b"", "root_path": "",
        "headers": [(b"content-type", content_type.encode("latin-1", "ignore")), (b"content-length", str(len(body)).encode())],
        "client": ("secure-channel", 0), "server": ("secure-channel", 0), "state": {}, "adhils_authenticated": True,
    }
    status, kind, chunks, sent = 500, "application/json", [], False

    async def receive():
        nonlocal sent
        if sent:
            return {"type": "http.disconnect"}
        sent = True
        return {"type": "http.request", "body": body, "more_body": False}

    async def send(message):
        nonlocal status, kind
        if message["type"] == "http.response.start":
            status = message["status"]
            kind = dict(message["headers"]).get(b"content-type", b"").decode("latin-1")
        elif message["type"] == "http.response.body":
            chunks.append(message.get("body", b""))

    try:
        await app(scope, receive, send)
    except Exception as exc:
        print(f"Request to {path} failed: {type(exc).__name__}")
        return 500, "application/json", b'{"detail":"Internal error"}'
    return status, kind, b"".join(chunks)


# 1. Health Endpoint
@app.get("/health")
def health():
    return {
        "status": "healthy",
        "service": "ADhils Fitness Backend",
        "gemini_active": gemini_service.client is not None,
        "faceswap_active": faceswap_service.swapper is not None,
        "sync_kinds": list(sync_store.SYNC_KINDS),
        "timestamp": datetime.utcnow().isoformat()
    }

# 2. User Onboarding & Selfie Upload
@app.post("/api/v1/user/onboard")
async def onboard_user(
    name: str = Form(...),
    email: Optional[str] = Form(None),
    archetype: str = Form("Athletic Lean"),
    equipment: str = Form("Home Gym"),
    user_id: Optional[str] = Form(None),
    selfie: Optional[UploadFile] = File(None)
):
    clean_name = _clean_label(name, max_len=80, default="Athlete")
    clean_email = _clean_label(email, max_len=120, default="") if email else None
    clean_archetype = _clean_label(archetype, max_len=80, default="Athletic Lean")
    clean_equipment = _clean_label(equipment, max_len=160, default="Home Gym")
    known_id = _validate_user_id(user_id) if user_id else None
    selfie_path = None

    if selfie:
        selfie_path, _ = await save_photo(selfie, SELFIES_DIR)
        encrypt_photo(selfie_path)

    conn = get_connection()
    try:
        cursor = conn.cursor()
        # Registering again updates the same user instead of splitting their history.
        updated = 0
        if known_id:
            updated = cursor.execute("""
                UPDATE users SET name = ?, email = COALESCE(?, email), goal_archetype = ?, equipment_preset = ?,
                    selfie_path = COALESCE(?, selfie_path), updated_at = CURRENT_TIMESTAMP WHERE id = ?
            """, (clean_name, clean_email, clean_archetype, clean_equipment, selfie_path, known_id)).rowcount
        user_id = known_id if updated else str(uuid.uuid4())
        if not updated:
            cursor.execute("""
                INSERT INTO users (id, name, email, goal_archetype, equipment_preset, selfie_path)
                VALUES (?, ?, ?, ?, ?, ?)
            """, (user_id, clean_name, clean_email, clean_archetype, clean_equipment, selfie_path))
        conn.commit()
    finally:
        conn.close()

    return {
        "user_id": user_id,
        "name": clean_name,
        "goal_archetype": clean_archetype,
        "selfie_uploaded": selfie_path is not None,
        "message": "User onboarded successfully"
    }

# 3. Select Goal Archetype
@app.post("/api/v1/user/goal-archetype")
def set_goal_archetype(req: GoalArchetypeRequest):
    clean_archetype = _clean_label(req.archetype, max_len=80, default="Athletic Lean")
    conn = get_connection()
    try:
        cursor = conn.cursor()
        cursor.execute("UPDATE users SET goal_archetype = ? WHERE id = ?", (clean_archetype, req.user_id))
        conn.commit()
    finally:
        conn.close()
    return {"status": "success", "user_id": req.user_id, "goal_archetype": clean_archetype}

# 4. Generate Workout via Gemini Pro Engine
@app.post("/api/v1/ai/generate-workout")
async def generate_workout(req: WorkoutGenerateRequest):
    conn = get_connection()
    try:
        cursor = conn.cursor()
        cursor.execute("SELECT * FROM users WHERE id = ?", (req.user_id,))
        row = cursor.fetchone()
    finally:
        conn.close()

    clean_arch = _clean_label(req.archetype, max_len=80, default="Athletic Lean")
    profile = dict(row) if row else {"name": "Athlete", "goal_archetype": clean_arch}
    effective_archetype = clean_arch or profile.get("goal_archetype", "Athletic Lean")
    clean_muscles = [_clean_label(m, max_len=40) for m in (req.fresh_muscles or [])[:12] if m and m.strip()]
    clean_equipment = [_clean_label(e, max_len=40) for e in (req.equipment or [])[:20] if e and e.strip()]

    async with _AI_SEMAPHORE:
        workout = await run_in_threadpool(
            gemini_service.generate_workout,
            profile,
            effective_archetype,
            clean_muscles or ["Chest", "Shoulders", "Back"],
            clean_equipment or ["Bodyweight"],
            [str(e)[:80] for e in (req.excluded or [])],
        )
    return workout

# 5. Interactive Chat with Coach
@app.post("/api/v1/ai/chat")
async def chat_with_coach(req: ChatRequest):
    conn = get_connection()
    try:
        cursor = conn.cursor()
        cursor.execute("SELECT * FROM users WHERE id = ?", (req.user_id,))
        row = cursor.fetchone()
    finally:
        conn.close()

    context = dict(row) if row else {"name": "Athlete", "goal_archetype": "Athletic Lean"}
    async with _AI_SEMAPHORE:
        reply = await run_in_threadpool(
            gemini_service.chat_with_coach,
            req.message[:4000],
            (req.history or [])[-12:],
            context,
        )
    if reply is None:
        return {"reply": "The AI coach is unavailable right now, so this question wasn't answered.", "source": "unavailable"}
    return {"reply": reply, "source": "gemini"}


@app.post("/api/v1/ai/generate-picture")
async def generate_picture(
    exercise_id: str = Form(...),
    pose: int = Form(0),
    headshot: UploadFile = File(...),
):
    from scripts.build_verified_exercise_media import VERIFIED_EXERCISES

    if exercise_id not in VERIFIED_EXERCISES or pose not in (0, 1):
        raise HTTPException(status_code=400, detail="An exact reviewed exercise frame is required")
    template = Path(__file__).resolve().parents[1] / "videos" / "source_frames" / f"{exercise_id}_{pose}.jpg"
    if not template.is_file():
        raise HTTPException(status_code=404, detail="Reviewed exercise frame is missing")
    headshot_path, _ = await save_photo(headshot, SELFIES_DIR)
    output_name = f"{uuid.uuid4().hex}.png"
    output_path = os.path.join(AVATARS_DIR, output_name)
    try:
        async with _AI_SEMAPHORE:
            result = await run_in_threadpool(
                gemini_service.generate_visual,
                f"Exact {exercise_id} exercise, {'start' if pose == 0 else 'peak'} position.",
                headshot_path, str(template), output_path, faceswap_service,
            )
        encrypt_photo(output_path)
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    finally:
        if os.path.exists(headshot_path):
            os.remove(headshot_path)
    return {"mode": result["mode"], "image_url": f"/static/avatars/{output_name}"}

# 6. Weekly Photo Check-in & Progress Upload
@app.post("/api/v1/progress/checkin")
@app.post("/api/v1/checkin")
async def log_weekly_checkin(
    user_id: str = Form(...),
    week_number: int = Form(...),
    weight_lbs: Optional[float] = Form(None),
    front_photo: Optional[UploadFile] = File(None),
    side_photo: Optional[UploadFile] = File(None),
    client_checkin_id: Optional[str] = Form(None),
    consent_external_ai: bool = Form(False)
):
    clean_uid = _validate_user_id(user_id)
    if week_number < 1 or week_number > 520:
        raise HTTPException(status_code=400, detail="week_number must be between 1 and 520")
    if weight_lbs is not None and (weight_lbs <= 0 or weight_lbs > 1500):
        raise HTTPException(status_code=400, detail="Invalid weight_lbs")

    checkin_id = _validate_user_id(client_checkin_id) if client_checkin_id else str(uuid.uuid4())
    conn = get_connection()
    try:
        # Checked before any photo is stored.
        if not conn.execute("SELECT 1 FROM users WHERE id = ?", (clean_uid,)).fetchone():
            raise HTTPException(status_code=404, detail="Unknown user")
        done = conn.execute("SELECT * FROM weekly_checkins WHERE id = ?", (checkin_id,)).fetchone()
    finally:
        conn.close()
    if done:
        if done["user_id"] != clean_uid:
            raise HTTPException(status_code=409, detail="Check-in ID is already in use")
        return _checkin_reply(done)

    saved: List[str] = []
    try:
        return await _store_checkin(checkin_id, clean_uid, week_number, weight_lbs, front_photo, side_photo, consent_external_ai, saved)
    except BaseException:
        # Includes cancellation: a check-in that isn't recorded leaves no photos behind.
        for path in saved:
            delete_photo(path)
        raise


def _checkin_reply(row) -> dict:
    return {
        "checkin_id": row["id"], "week_number": row["week_number"], "front_photo_url": row["front_photo_url"],
        "side_photo_url": row["side_photo_url"], "ai_analysis": row["ai_analysis"],
    }


async def _store_checkin(checkin_id: str, clean_uid: str, week_number: int, weight_lbs: Optional[float],
                         front_photo: Optional[UploadFile], side_photo: Optional[UploadFile], consent: bool, saved: List[str]) -> dict:
    today = datetime.now().date().isoformat()
    front_url, side_url = None, None
    f_path, s_path = None, None

    if front_photo:
        f_path, f_name = await save_photo(front_photo, GALLERY_DIR)
        saved.append(f_path)
        encrypt_photo(f_path)
        front_url = f"/static/gallery/{f_name}"

    if side_photo:
        s_path, s_name = await save_photo(side_photo, GALLERY_DIR)
        saved.append(s_path)
        encrypt_photo(s_path)
        side_url = f"/static/gallery/{s_name}"

    # Compare real front/side photos with the user's previous front check-in.
    analysis = "Photo saved. AI visual analysis is unavailable; no body composition assessment was performed."
    if not consent:
        analysis = "Photo saved. It was not sent for AI analysis."
    # Photos go to Google only with consent given for this check-in.
    if consent and front_photo and front_url and f_path:
        conn = get_connection()
        try:
            previous = conn.execute(
                "SELECT front_photo_url FROM weekly_checkins WHERE user_id = ? "
                "AND front_photo_url IS NOT NULL ORDER BY checkin_date DESC LIMIT 1", (clean_uid,)
            ).fetchone()
            user = conn.execute("SELECT goal_archetype FROM users WHERE id = ?", (clean_uid,)).fetchone()
        finally:
            conn.close()
        baseline_path = None
        if previous and previous["front_photo_url"]:
            candidate = Path(GALLERY_DIR) / Path(previous["front_photo_url"]).name
            if photo_exists(candidate):
                baseline_path = str(candidate)
        async with _AI_SEMAPHORE:
            analysis = await run_in_threadpool(
                gemini_service.analyze_weekly_progress,
                f_path, baseline_path, user["goal_archetype"] if user else "Athletic Lean",
                s_path if side_photo and side_url else None,
            )

    conn = get_connection()
    try:
        cursor = conn.cursor()
        cursor.execute("""
            INSERT INTO weekly_checkins (id, user_id, week_number, checkin_date, front_photo_url, side_photo_url, weight_lbs, ai_analysis)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
        """, (checkin_id, clean_uid, week_number, today, front_url, side_url, weight_lbs, analysis))
        conn.commit()
    finally:
        conn.close()

    return {
        "checkin_id": checkin_id,
        "week_number": week_number,
        "front_photo_url": front_url,
        "side_photo_url": side_url,
        "ai_analysis": analysis
    }

# 6a. Food photo estimate
_food_locks: Dict[str, asyncio.Lock] = defaultdict(asyncio.Lock)


def _clean_food_photo(data: bytes) -> bytes:
    """Decodes and re-encodes the picture, which also drops location and other metadata."""
    with Image.open(io.BytesIO(data)) as image:
        if image.format not in ("JPEG", "PNG", "WEBP") or image.width * image.height > 50_000_000:
            raise ValueError("Unsupported image")
        picture = ImageOps.exif_transpose(image).convert("RGB")
    picture.thumbnail((1280, 1280))
    out = io.BytesIO()
    picture.save(out, "JPEG", quality=85)
    return out.getvalue()


@app.post("/api/v1/food/estimate")
async def estimate_food(user_id: str = Form(...), request_id: str = Form(...), consent_external_ai: bool = Form(False), photo: UploadFile = File(...)):
    """The photo is held in memory for this request only. It goes to Google only with consent."""
    if not consent_external_ai:
        raise HTTPException(status_code=403, detail="Consent is required")
    rid = _validate_user_id(request_id)
    data = await photo.read(10 * 1024 * 1024 + 1)
    if len(data) > 10 * 1024 * 1024:
        raise HTTPException(status_code=413, detail="Image exceeds 10 MB")
    conn = get_connection()
    try:
        uid = _known_user(conn, user_id)
    finally:
        conn.close()
    context, lock_key = f"food|{uid}|{rid}", f"{uid}|{rid}"
    try:
        # Two copies of one request wait for the same answer.
        async with _food_locks[lock_key]:
            conn = get_connection()
            try:
                row = conn.execute("SELECT answer FROM food_estimates WHERE user_id = ? AND request_id = ?", (uid, rid)).fetchone()
            finally:
                conn.close()
            if row:
                return json.loads(open_text(row["answer"], context))
            try:
                picture = await run_in_threadpool(_clean_food_photo, data)
            except (UnidentifiedImageError, Image.DecompressionBombError, ValueError, OSError) as exc:
                raise HTTPException(status_code=415, detail="Invalid image data") from exc
            async with _AI_SEMAPHORE:
                answer = await run_in_threadpool(gemini_service.estimate_food, picture)
            if answer is None:
                return {"status": "unavailable"}
            # Only a real estimate is remembered, so "Try again" can lead to a different answer.
            if answer["status"] != "estimated":
                return answer
            conn = get_connection()
            try:
                conn.execute("INSERT OR IGNORE INTO food_estimates (user_id, request_id, answer) VALUES (?, ?, ?)", (uid, rid, seal_text(json.dumps(answer), context)))
                conn.commit()
            finally:
                conn.close()
            return answer
    finally:
        _food_locks.pop(lock_key, None)


# 6b. Offline sync
class SyncChangeModel(BaseModel):
    key: str = Field(..., max_length=140)
    base_rev: int = Field(..., ge=0)
    hash: str = Field(default="", max_length=64)
    deleted: bool = False
    payload: Optional[str] = None

class SyncPushModel(BaseModel):
    user_id: str = Field(..., min_length=1, max_length=80)
    changes: List[SyncChangeModel] = Field(..., max_length=100)

class SyncPullModel(BaseModel):
    user_id: str = Field(..., min_length=1, max_length=80)
    cursor: int = Field(default=0, ge=0)

def _known_user(conn, user_id: str) -> str:
    uid = _validate_user_id(user_id)
    if not conn.execute("SELECT 1 FROM users WHERE id = ?", (uid,)).fetchone():
        raise HTTPException(status_code=404, detail="Unknown user")
    return uid

@app.post("/api/v1/sync/push")
def sync_push(req: SyncPushModel):
    changes = [c.model_dump() for c in req.changes]
    try:
        for change in changes:
            sync_store.check_change(change)
    except ValueError as exc:
        raise HTTPException(status_code=422, detail="Invalid record") from exc
    if len({c["key"] for c in changes}) != len(changes):
        raise HTTPException(status_code=422, detail="Each record may appear once")
    conn = get_connection()
    try:
        uid = _known_user(conn, req.user_id)
        return {"results": sync_store.push(conn, uid, changes), "top": sync_store.top(conn, uid)}
    finally:
        conn.close()

@app.post("/api/v1/sync/pull")
def sync_pull(req: SyncPullModel):
    conn = get_connection()
    try:
        return sync_store.pull(conn, _known_user(conn, req.user_id), req.cursor)
    finally:
        conn.close()

@app.delete("/api/v1/user/{user_id}")
def delete_user(user_id: str):
    """Deletes one user's rows, sync history and photos. Files are named only from that user's own rows."""
    conn = get_connection()
    try:
        uid = _known_user(conn, user_id)
        photos = [Path(GALLERY_DIR) / Path(url).name
                  for row in conn.execute("SELECT front_photo_url, side_photo_url, back_photo_url FROM weekly_checkins WHERE user_id = ?", (uid,))
                  for url in tuple(row) if url]
        selfie = conn.execute("SELECT selfie_path FROM users WHERE id = ?", (uid,)).fetchone()["selfie_path"]
        if selfie:
            photos.append(Path(SELFIES_DIR) / Path(selfie).name)
        for path in photos:
            delete_photo(path)
        for table in ("food_estimates", "sync_history", "sync_records", "weekly_checkins", "personalized_videos", "workout_history"):
            conn.execute(f"DELETE FROM {table} WHERE user_id = ?", (uid,))
        conn.execute("DELETE FROM users WHERE id = ?", (uid,))
        conn.commit()
    finally:
        conn.close()
    return {"status": "deleted", "photos_deleted": len(photos)}

# 7. Get Gallery & Progress History
@app.get("/api/v1/progress/gallery")
def get_gallery(user_id: str = Query(...)):
    clean_uid = _validate_user_id(user_id)
    conn = get_connection()
    try:
        cursor = conn.cursor()
        cursor.execute("SELECT * FROM weekly_checkins WHERE user_id = ? ORDER BY week_number ASC", (clean_uid,))
        rows = cursor.fetchall()
        cursor.execute("SELECT goal_archetype, goal_avatar_url FROM users WHERE id = ?", (clean_uid,))
        user_row = cursor.fetchone()
    finally:
        conn.close()

    checkins = [dict(r) for r in rows]
    goal_archetype = user_row["goal_archetype"] if user_row else "Athletic Lean"
    goal_avatar_url = user_row["goal_avatar_url"] if user_row else None

    return {
        "user_id": clean_uid,
        "goal_archetype": goal_archetype,
        "goal_avatar_url": goal_avatar_url,
        "checkins": checkins,
        "total_checkins": len(checkins)
    }
