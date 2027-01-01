#!/usr/bin/env python3
"""Prepare reviewable Google Flow jobs for the exercise video catalog.

This script makes no network requests and spends no credits. Side-view jobs
remain blocked until matching side pose references exist for that exercise.
"""

import argparse
import json
from pathlib import Path

from generate_exercise_motion import CANDIDATES, ROOT, SOURCE_FRAMES, catalog_entries


HEADSHOT = SOURCE_FRAMES / "user_headshot_reference.jpg"
CREDITS_PER_CLIP = 20  # Flow Veo 3.1 Fast for a non-Ultra subscriber.
STATIC_EXERCISES = {
    "wall-sit", "plank", "side-plank", "hollow-hold", "suitcase-hold", "childs-pose",
}


def prompt_for(exercise_id: str, exercise: dict[str, str], angle: str) -> str:
    if (exercise_id, angle) == ("band-row", "front"):
        # The generic identity wording triggered Flow's prominent-person filter.
        return (CANDIDATES / "band-row_front_flow_prompt_v2.txt").read_text().strip()
    exercise_prompt = CANDIDATES / f"{exercise_id}_{angle}_flow_prompt.txt"
    if exercise_prompt.is_file():
        return exercise_prompt.read_text().strip()
    view = "head-on front" if angle == "front" else "strict 90-degree left side profile"
    name = exercise["name"]
    static = exercise_id in STATIC_EXERCISES
    action = (
        "Maintain the exact exercise position for the full clip with natural breathing and small balance adjustments."
        if static else
        "Begin in the first pose reference, perform one complete repetition through the peak pose reference, "
        "and return under control to the first pose. Start and end in the same exercise position. "
        "Do not spend time setting up, walking into frame, picking up or racking equipment."
    )
    return (
        f"Create exactly one 8-second 9:16 Veo 3.1 Fast photorealistic workout video of {name}. "
        "Use the headshot reference only for the adult man's facial identity, hair and mustache. "
        "Use the exercise pose references for the exact start and peak positions, equipment and dark gym. "
        "Keep the same man in plain black athletic clothing and black trainers throughout. "
        f"Use a fixed {view} camera with the full body and equipment visible, no cuts or zooms. "
        f"Setup: {exercise['setup']} Movement: {exercise['movement']} {action} "
        "Keep realistic anatomy, stable equipment, exercise-specific joint alignment and natural human speed. "
        "No extra people, outfit changes or text. Return silent video with no speech, music or sound effects."
    )


def pose_frame(exercise_id: str, angle: str, index: int) -> Path:
    if (exercise_id, angle) == ("reverse-fly", "front"):
        wide = SOURCE_FRAMES / f"reverse-fly_front_wide_{index}.png"
        if wide.is_file():
            return wide
    if (exercise_id, angle) == ("dumbbell-swing", "side"):
        single_weight = SOURCE_FRAMES / f"dumbbell-swing_side_v3_{index}.png"
        if single_weight.is_file():
            return single_weight
    if (exercise_id, angle) == ("hip-thrust", "front"):
        suffix = "0_v4" if index == 0 else "1_v4"
        corrected = SOURCE_FRAMES / f"hip-thrust_front_portrait_{suffix}.png"
        if corrected.is_file():
            return corrected
    if (exercise_id, angle, index) == ("row", "front", 1):
        corrected_peak = SOURCE_FRAMES / "row_front_peak_v3.png"
        if corrected_peak.is_file():
            return corrected_peak
    if (exercise_id, angle) == ("mountain-climber", "front"):
        # The original portrait pair placed the rear shoe at the frame edge.
        # Keep both limbs visible during the knee drive with wider matching poses.
        wide = SOURCE_FRAMES / f"mountain-climber_front_wide_{index}.png"
        if wide.is_file():
            return wide
    if angle == "front" and exercise_id in {"band-face-pull", "superman-pull"}:
        # These original Front pairs change the setup or pose too much between
        # images. Require corrected matching pairs before spending Flow credits.
        return SOURCE_FRAMES / f"{exercise_id}_front_portrait_{index}.png"
    if (exercise_id, angle) == ("band-row", "front"):
        face_on = SOURCE_FRAMES / f"band-row_front_v2_{index}.png"
        if face_on.is_file():
            return face_on
    if (exercise_id, angle, index) == ("calf-raise", "front", 1):
        grounded_peak = SOURCE_FRAMES / "calf-raise_front_1_grounded.png"
        if grounded_peak.is_file():
            return grounded_peak
    suffix = "_side" if angle == "side" else ""
    stem = f"{exercise_id}{suffix}_{index}"
    preferred = ([SOURCE_FRAMES / f"{exercise_id}_front_portrait_{index}.png",
                  SOURCE_FRAMES / f"{exercise_id}_front_{index}.png"] if angle == "front" else [])
    preferred += [SOURCE_FRAMES / f"{stem}.png", SOURCE_FRAMES / f"{stem}.jpg"]
    return next((path for path in preferred if path.is_file()), preferred[-1])


def make_manifest() -> dict:
    entries = catalog_entries()
    jobs = []
    for exercise_id, exercise in entries.items():
        for angle in ("front", "side"):
            start = pose_frame(exercise_id, angle, 0)
            peak = pose_frame(exercise_id, angle, 1)
            references = ([start, peak] if (exercise_id, angle) == ("band-row", "front")
                          else [HEADSHOT, start, peak])
            missing = [str(path.relative_to(ROOT)) for path in references if not path.is_file()]
            candidate = CANDIDATES / f"{exercise_id}_{angle}.mp4"
            status = "candidate_ready_for_review" if candidate.is_file() else (
                "needs_references" if missing else "ready_to_generate"
            )
            jobs.append({
                "exercise_id": exercise_id,
                "exercise_name": exercise["name"],
                "angle": angle,
                "status": status,
                "missing_references": missing,
                "references": [str(path.relative_to(ROOT)) for path in references],
                "candidate": str(candidate.relative_to(ROOT)),
                "estimated_flow_credits": CREDITS_PER_CLIP,
                "prompt": prompt_for(exercise_id, exercise, angle),
            })
    return {
        "generator": "Google Flow Veo 3.1 Fast",
        "format": "8 seconds, portrait 9:16, front and side separately",
        "note": "Enable Flow Settings > Return silent videos before generating. Inspect identity, motion and form before publishing. Publishing also strips audio.",
        "exercise_count": len(entries),
        "clip_count": len(jobs),
        "estimated_total_credits_before_retries": len(jobs) * CREDITS_PER_CLIP,
        "jobs": jobs,
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=CANDIDATES / "flow_catalog_jobs.json")
    args = parser.parse_args()
    manifest = make_manifest()
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(manifest, indent=2) + "\n")
    counts = {status: sum(job["status"] == status for job in manifest["jobs"])
              for status in ("candidate_ready_for_review", "ready_to_generate", "needs_references")}
    print(f"Wrote {args.output}: {manifest['exercise_count']} exercises, {manifest['clip_count']} clips, {counts}")


if __name__ == "__main__":
    main()
