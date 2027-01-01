#!/usr/bin/env python3
"""Stage an eight-second human exercise clip for review with Gemini Veo.

This script never replaces an app asset. Review the candidate before publishing it.
By default it prints the prompt and estimated charge without calling the API.
"""

import argparse
import base64
import json
import re
import subprocess
import sys
import time
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import urlparse
from urllib.request import Request, urlopen


ROOT = Path(__file__).resolve().parents[1]
CATALOG = ROOT / "core/src/main/kotlin/com/adhils/fitness/core/Catalog.kt"
SOURCE_FRAMES = ROOT / "media_source_frames"
CANDIDATES = ROOT / "media_candidates"
API_BASE = "https://generativelanguage.googleapis.com/v1beta"
MODEL = "veo-3.1-lite-generate-preview"
DURATION_SECONDS = 8
USD_PER_SECOND = 0.05  # Veo 3.1 Lite 720p, checked 2026-10-09.


def catalog_entries() -> dict[str, dict[str, str]]:
    pattern = re.compile(
        r'ex\("([^"]+)", "([^"]+)", "([^"]+)", "([^"]+)", "([^"]+)",\s*'
        r'"([^"]+)",\s*"([^"]+)"'
    )
    entries = {}
    for exercise_id, name, pattern_name, equipment, muscles, setup, movement in pattern.findall(CATALOG.read_text()):
        entries[exercise_id] = {
            "name": name,
            "pattern": pattern_name,
            "equipment": equipment,
            "muscles": muscles,
            "setup": setup,
            "movement": movement,
        }
    if len(entries) != 68:
        raise RuntimeError(f"Expected 68 catalog exercises, found {len(entries)}")
    return entries


def api_key() -> str:
    for line in (ROOT / ".env").read_text().splitlines():
        if line.startswith("GEMINI_API_KEY="):
            return line.split("=", 1)[1].strip().strip('"').strip("'")
    raise RuntimeError("GEMINI_API_KEY is missing from .env")


def prompt_for(exercise: dict[str, str], angle: str) -> str:
    view = "direct head-on front" if angle == "front" else "strict 90-degree left side profile"
    hold = exercise["pattern"] in {"Carry"} or "hold" in exercise["name"].lower() or exercise["name"].lower().startswith("child")
    action = (
        "Maintain the correct static posture throughout, with natural breathing and tiny realistic balance adjustments."
        if hold else
        "Perform two complete, smooth, controlled repetitions at normal human workout speed: "
        "start position, full intended movement, controlled return to start, then repeat."
    )
    return (
        f"One continuous eight-second real-time workout demonstration of {exercise['name']}. "
        f"Use the provided starting image as the first frame. Same adult man, face, black athletic outfit, "
        f"equipment, and dark gym throughout. Fixed camera at {view} angle, full body and all equipment "
        f"visible throughout; no cuts, zooms or camera moves. Setup: {exercise['setup']} "
        f"Movement: {exercise['movement']} {action} "
        "Use correct exercise form, stable feet and equipment, neutral joint alignment, and realistic anatomy. "
        "Do not change the exercise, add people or equipment, alter the face, create extra limbs, "
        "skip the return phase, or show a different camera angle. No narration, text, or music."
    )


def request_json(url: str, key: str, payload: dict | None = None) -> dict:
    data = json.dumps(payload).encode() if payload is not None else None
    headers = {"x-goog-api-key": key}
    if data is not None:
        headers["Content-Type"] = "application/json"
    request = Request(url, data=data, headers=headers)
    try:
        with urlopen(request, timeout=120) as response:
            return json.load(response)
    except HTTPError as error:
        detail = error.read().decode(errors="replace")[:600]
        raise RuntimeError(f"Gemini API returned HTTP {error.code}: {detail}") from error


def generate(exercise_id: str, angle: str, source: Path, output: Path, prompt: str) -> None:
    if not source.is_file():
        raise FileNotFoundError(f"Reviewed {angle} starting image is missing: {source}")
    if output.exists():
        raise FileExistsError(f"Candidate already exists: {output}")
    key = api_key()
    # Veo is asked for a landscape clip. Pad the portrait source so the full
    # exercise posture remains visible instead of letting the API crop limbs.
    start_image = subprocess.check_output([
        "ffmpeg", "-hide_banner", "-loglevel", "error", "-i", str(source),
        "-vf", "scale=1280:720:force_original_aspect_ratio=decrease,"
        "pad=1280:720:(ow-iw)/2:(oh-ih)/2:color=0x14151c,setsar=1",
        "-frames:v", "1", "-f", "image2pipe", "-vcodec", "mjpeg", "pipe:1",
    ])
    payload = {
        "instances": [{
            "prompt": prompt,
            "image": {"inlineData": {
                "mimeType": "image/jpeg",
                "data": base64.b64encode(start_image).decode("ascii"),
            }},
        }],
        "parameters": {
            "aspectRatio": "16:9",
            "durationSeconds": str(DURATION_SECONDS),
            "resolution": "720p",
            "personGeneration": "allow_adult",
            "numberOfVideos": 1,
        },
    }
    operation = request_json(f"{API_BASE}/models/{MODEL}:predictLongRunning", key, payload)
    name = operation.get("name")
    if not name or not name.startswith("operations/") and not name.startswith("models/"):
        raise RuntimeError(f"Unexpected generation operation: {str(operation)[:400]}")
    print(f"Submitted {exercise_id} {angle}: {name}", flush=True)
    deadline = time.monotonic() + 15 * 60
    while not operation.get("done"):
        if time.monotonic() > deadline:
            raise TimeoutError(f"Generation is still running: {name}")
        time.sleep(10)
        operation = request_json(f"{API_BASE}/{name}", key)
    if "error" in operation:
        raise RuntimeError(f"Generation failed: {operation['error']}")
    samples = operation.get("response", {}).get("generateVideoResponse", {}).get("generatedSamples", [])
    if not samples:
        raise RuntimeError(f"No generated video in operation: {str(operation)[:400]}")
    uri = samples[0].get("video", {}).get("uri", "")
    host = urlparse(uri).hostname or ""
    if not host.endswith("googleapis.com"):
        raise RuntimeError(f"Unexpected download host: {host}")
    output.parent.mkdir(parents=True, exist_ok=True)
    temporary = output.with_suffix(".partial.mp4")
    request = Request(uri, headers={"x-goog-api-key": key})
    with urlopen(request, timeout=180) as response, temporary.open("wb") as stream:
        while chunk := response.read(1024 * 1024):
            stream.write(chunk)
    duration = subprocess.check_output([
        "ffprobe", "-v", "error", "-show_entries", "format=duration",
        "-of", "default=noprint_wrappers=1:nokey=1", str(temporary),
    ], text=True).strip()
    if not 6.0 <= float(duration) <= 10.0:
        raise RuntimeError(f"Unexpected video duration: {duration}s")
    temporary.rename(output)
    output.with_suffix(".prompt.txt").write_text(prompt + "\n")
    print(f"Saved {output} ({duration}s). Review the movement before publishing.")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("exercise_id")
    parser.add_argument("angle", choices=("front", "side"))
    parser.add_argument("--execute", action="store_true", help="Start a billed Gemini Veo request")
    parser.add_argument("--source", type=Path, help="Reviewed starting image in media_source_frames; front defaults to <id>_0.jpg, side to <id>_side_0.jpg")
    args = parser.parse_args()
    entries = catalog_entries()
    if args.exercise_id not in entries:
        parser.error(f"Unknown exercise: {args.exercise_id}")
    default_name = f"{args.exercise_id}_0.jpg" if args.angle == "front" else f"{args.exercise_id}_side_0.jpg"
    source = args.source or SOURCE_FRAMES / default_name
    output = CANDIDATES / f"{args.exercise_id}_{args.angle}.mp4"
    prompt = prompt_for(entries[args.exercise_id], args.angle)
    print(f"Source: {source}\nCandidate: {output}\nEstimated successful generation: ${DURATION_SECONDS * USD_PER_SECOND:.2f}\nPrompt:\n{prompt}")
    if args.execute:
        generate(args.exercise_id, args.angle, source, output, prompt)


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print(f"Error: {error}", file=sys.stderr)
        raise SystemExit(1)
