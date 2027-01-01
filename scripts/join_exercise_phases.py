#!/usr/bin/env python3
"""Join two reviewed four-second motion phases into one silent app candidate."""

import argparse
import subprocess
from pathlib import Path

from generate_exercise_motion import CANDIDATES, catalog_entries
from publish_exercise_motion import probe


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("exercise_id")
    parser.add_argument("angle", choices=("front", "side"))
    args = parser.parse_args()
    if args.exercise_id not in catalog_entries():
        parser.error(f"Unknown exercise: {args.exercise_id}")

    stem = f"{args.exercise_id}_{args.angle}"
    first = CANDIDATES / f"{stem}_up.mp4"
    second = CANDIDATES / f"{stem}_down.mp4"
    output = CANDIDATES / f"{stem}.mp4"
    if output.exists():
        parser.error(f"Output already exists; review or move it first: {output}")
    for path in (first, second):
        if not path.is_file():
            parser.error(f"Missing reviewed phase: {path}")
        duration, width, height = probe(path)
        if not 3.0 <= duration <= 5.0 or width >= height or height < 720:
            parser.error(f"Expected a 3–5s portrait phase, got {duration:.2f}s {width}x{height}: {path}")
    if probe(first)[1:] != probe(second)[1:]:
        parser.error("Both phases must have the same pixel dimensions")

    temporary = output.with_suffix(".partial.mp4")
    subprocess.run([
        "ffmpeg", "-hide_banner", "-loglevel", "error", "-y",
        "-i", str(first), "-i", str(second),
        "-filter_complex",
        "[0:v:0]fps=24,setsar=1[v0];[1:v:0]fps=24,setsar=1[v1];"
        "[v0][v1]concat=n=2:v=1:a=0[out]",
        "-map", "[out]", "-an", "-c:v", "libx264", "-crf", "20",
        "-preset", "medium", "-pix_fmt", "yuv420p", "-movflags", "+faststart",
        str(temporary),
    ], check=True)
    duration, width, height = probe(temporary)
    if not 6.0 <= duration <= 10.0:
        temporary.unlink(missing_ok=True)
        parser.error(f"Unexpected combined duration: {duration:.2f}s")
    temporary.rename(output)
    print(f"Saved silent candidate: {output} ({duration:.2f}s, {width}x{height})")
    print("Review the join and full motion before publishing.")


if __name__ == "__main__":
    main()
