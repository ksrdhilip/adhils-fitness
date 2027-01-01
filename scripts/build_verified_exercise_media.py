"""Package reviewed exercise keyframes without borrowing another movement or angle.

The source frames are checked into media_source_frames. Run this script after replacing
them with newly reviewed images. It builds a short, looping start/peak demonstration,
matching thumbnails, and the Android copies. The iOS target bundles videos/ directly.
"""

from pathlib import Path
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[1]
VIDEOS = ROOT / "videos"
FRAMES = ROOT / "media_source_frames"
ANDROID = ROOT / "app/src/main/assets/videos"

VERIFIED_EXERCISES = tuple(sorted(
    path.stem.removesuffix("_0") for path in FRAMES.glob("*_0.jpg")
    if (FRAMES / f"{path.stem.removesuffix('_0')}_1.jpg").is_file()
))


def build(exercise_id: str) -> None:
    if (VIDEOS / f"{exercise_id}_front.mp4").is_file() and (VIDEOS / f"{exercise_id}_side.mp4").is_file():
        print(f"Skipped {exercise_id}: reviewed motion clips are already published")
        return
    first = FRAMES / f"{exercise_id}_0.jpg"
    second = FRAMES / f"{exercise_id}_1.jpg"
    if not first.is_file() or not second.is_file():
        raise FileNotFoundError(f"Missing reviewed frames for {exercise_id}")
    thumbnails = VIDEOS / "thumbs"
    thumbnails.mkdir(parents=True, exist_ok=True)
    ANDROID.mkdir(parents=True, exist_ok=True)
    (ANDROID / "thumbs").mkdir(parents=True, exist_ok=True)
    for index, source in enumerate((first, second)):
        name = f"{exercise_id}_{index}.jpg"
        shutil.copyfile(source, thumbnails / name)
        shutil.copyfile(source, ANDROID / "thumbs" / name)

    output = VIDEOS / f"{exercise_id}.mp4"
    # A hard cut keeps the anatomically reviewed keyframes intact; morphing between
    # different AI stills creates false limbs, equipment, and exercise positions.
    subprocess.run([
        "ffmpeg", "-hide_banner", "-loglevel", "error", "-y",
        "-loop", "1", "-t", "0.75", "-i", str(first),
        "-loop", "1", "-t", "0.75", "-i", str(second),
        "-filter_complex",
        "[0:v]scale=960:540:force_original_aspect_ratio=decrease,"
        "pad=960:540:(ow-iw)/2:(oh-ih)/2,setsar=1,fps=24[a];"
        "[1:v]scale=960:540:force_original_aspect_ratio=decrease,"
        "pad=960:540:(ow-iw)/2:(oh-ih)/2,setsar=1,fps=24[b];"
        "[a][b]concat=n=2:v=1:a=0,format=yuv420p[out]",
        "-map", "[out]", "-an", "-c:v", "libx264", "-preset", "fast",
        "-crf", "24", "-movflags", "+faststart", str(output),
    ], check=True)
    shutil.copyfile(output, ANDROID / output.name)


if __name__ == "__main__":
    for exercise in VERIFIED_EXERCISES:
        build(exercise)
        print(f"Built {exercise}")
