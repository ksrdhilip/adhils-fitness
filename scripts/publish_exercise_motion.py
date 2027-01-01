#!/usr/bin/env python3
"""Publish a manually reviewed Front/Side exercise video pair into both app bundles."""

import argparse
import shutil
import subprocess
from pathlib import Path

from generate_exercise_motion import CANDIDATES, ROOT, catalog_entries


VIDEOS = ROOT / "videos"
ANDROID = ROOT / "app/src/main/assets/videos"


def probe(path: Path) -> tuple[float, int, int]:
    result = subprocess.check_output([
        "ffprobe", "-v", "error", "-select_streams", "v:0",
        "-show_entries", "stream=width,height:format=duration",
        "-of", "default=noprint_wrappers=1", str(path),
    ], text=True)
    fields = dict(line.split("=", 1) for line in result.splitlines() if "=" in line)
    return float(fields["duration"]), int(fields["width"]), int(fields["height"])


def has_audio(path: Path) -> bool:
    result = subprocess.check_output([
        "ffprobe", "-v", "error", "-select_streams", "a",
        "-show_entries", "stream=codec_name", "-of", "csv=p=0", str(path),
    ], text=True)
    return bool(result.strip())


def thumbnail(video: Path, target: Path, seconds: float) -> None:
    subprocess.run([
        "ffmpeg", "-hide_banner", "-loglevel", "error", "-y",
        "-ss", str(seconds), "-i", str(video), "-frames:v", "1", "-q:v", "3", str(target),
    ], check=True)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("exercise_id")
    parser.add_argument("--publish", action="store_true", help="Copy both reviewed candidates into app assets")
    args = parser.parse_args()
    if args.exercise_id not in catalog_entries():
        parser.error(f"Unknown exercise: {args.exercise_id}")
    candidates = {angle: CANDIDATES / f"{args.exercise_id}_{angle}.mp4" for angle in ("front", "side")}
    for angle, path in candidates.items():
        if not path.is_file():
            parser.error(f"Missing {angle} candidate: {path}")
        duration, width, height = probe(path)
        landscape_ok = width >= 960 and height >= 540
        portrait_ok = width >= 400 and height >= 640
        if not 6.0 <= duration <= 10.0 or not (landscape_ok or portrait_ok):
            parser.error(f"Invalid {angle} candidate ({duration:.2f}s, {width}x{height}): {path}")
        print(f"{angle}: {path} ({duration:.2f}s, {width}x{height})")
    if not args.publish:
        print("Review both clips for correct identity and exercise form, then rerun with --publish.")
        return

    for target_root in (VIDEOS, ANDROID):
        (target_root / "thumbs").mkdir(parents=True, exist_ok=True)
        for angle, source in candidates.items():
            target_video = target_root / f"{args.exercise_id}_{angle}.mp4"
            # The app demonstrates form silently. Removing Veo audio saves bundle space.
            subprocess.run([
                "ffmpeg", "-hide_banner", "-loglevel", "error", "-y",
                "-i", str(source), "-map", "0:v:0", "-an", "-c:v", "copy",
                "-movflags", "+faststart", str(target_video),
            ], check=True)
            if has_audio(target_video):
                raise RuntimeError(f"Published clip unexpectedly contains audio: {target_video}")
            for index, seconds in enumerate((0.3, 2.3)):
                thumbnail(target_video, target_root / "thumbs" / f"{args.exercise_id}_{angle}_{index}.jpg", seconds)
        for index in (0, 1):
            shutil.copyfile(
                target_root / "thumbs" / f"{args.exercise_id}_front_{index}.jpg",
                target_root / "thumbs" / f"{args.exercise_id}_{index}.jpg",
            )
        (target_root / f"{args.exercise_id}.mp4").unlink(missing_ok=True)
    print(f"Published Front and Side videos for {args.exercise_id} to iOS and Android assets.")


if __name__ == "__main__":
    main()
