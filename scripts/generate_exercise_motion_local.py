#!/usr/bin/env python3
"""Generate a local LTX image-to-video candidate for an exercise angle.

Install PyTorch, Diffusers, Transformers, Accelerate, Pillow, and imageio-ffmpeg
in a Python 3.12 environment. Download the LTX-Video-0.9.5 Diffusers model
separately, then pass its directory with --model-dir. Nothing is uploaded.
Candidates are never copied into app assets by this script.
"""

import argparse
import os
import sys
from pathlib import Path

from generate_exercise_motion import CANDIDATES, SOURCE_FRAMES, catalog_entries, prompt_for


def generate(model_dir: Path, source: Path, output: Path, prompt: str, frames: int, steps: int) -> None:
    os.environ.setdefault("PYTORCH_ENABLE_MPS_FALLBACK", "1")
    import torch
    from diffusers import LTXImageToVideoPipeline
    from diffusers.utils import export_to_video
    from PIL import Image, ImageOps

    if not torch.backends.mps.is_available():
        raise RuntimeError("PyTorch MPS is unavailable. Run on an Apple Silicon Mac with MPS enabled.")
    if not (model_dir / "model_index.json").is_file():
        raise FileNotFoundError(f"LTX Diffusers model missing from {model_dir}")
    for component in ("text_encoder", "transformer", "vae"):
        if not list((model_dir / component).glob("*.safetensors")):
            raise FileNotFoundError(f"Incomplete LTX download: {component} weights are missing in {model_dir}")
    if output.exists():
        raise FileExistsError(f"Candidate already exists: {output}")

    # The source is portrait. Keep the full body in view so limbs/equipment are
    # never cropped out of a form demonstration.
    with Image.open(source) as original:
        image = ImageOps.pad(original.convert("RGB"), (448, 704), color=(20, 21, 28))

    pipeline = LTXImageToVideoPipeline.from_pretrained(
        model_dir, torch_dtype=torch.bfloat16, local_files_only=True
    ).to("mps")
    pipeline.vae.enable_tiling()
    pipeline.vae.enable_slicing()
    video = pipeline(
        image=image,
        prompt=prompt,
        negative_prompt=(
            "incorrect exercise, anatomically impossible movement, extra limbs, "
            "deformed hands, distorted equipment, camera motion, scene change, "
            "slow motion, frozen pose, flicker, text, watermark"
        ),
        width=448,
        height=704,
        num_frames=frames,
        frame_rate=24,
        num_inference_steps=steps,
        guidance_scale=3.0,
        decode_timestep=0.05,
        decode_noise_scale=0.025,
        generator=torch.Generator(device="cpu").manual_seed(42),
    ).frames[0]
    output.parent.mkdir(parents=True, exist_ok=True)
    export_to_video(video, str(output), fps=24)
    output.with_suffix(".prompt.txt").write_text(prompt + "\n")
    print(f"Saved local candidate: {output}. Review form before publishing.")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("exercise_id")
    parser.add_argument("angle", choices=("front", "side"))
    parser.add_argument("--model-dir", type=Path, default=Path("/private/tmp/adhils-ltx-095"))
    parser.add_argument("--source", type=Path)
    parser.add_argument("--pilot", action="store_true", help="Short 2-second trial; never eligible for publishing")
    parser.add_argument("--execute", action="store_true", help="Run local inference; no API request or charge")
    args = parser.parse_args()
    entries = catalog_entries()
    if args.exercise_id not in entries:
        parser.error(f"Unknown exercise: {args.exercise_id}")
    source = args.source or SOURCE_FRAMES / (
        f"{args.exercise_id}_0.jpg" if args.angle == "front" else f"{args.exercise_id}_side_0.jpg"
    )
    if not source.is_file():
        parser.error(f"Reviewed starting image missing: {source}")
    frames, steps = (49, 20) if args.pilot else (193, 50)
    suffix = "_pilot" if args.pilot else ""
    output = CANDIDATES / f"{args.exercise_id}_{args.angle}{suffix}.mp4"
    prompt = prompt_for(entries[args.exercise_id], args.angle)
    if args.pilot:
        prompt = prompt.replace("eight-second", "two-second").replace(
            "Perform two complete, smooth, controlled repetitions at normal human workout speed: "
            "start position, full intended movement, controlled return to start, then repeat.",
            "Perform one smooth, controlled repetition at normal human workout speed: "
            "start position, full intended movement, then controlled return to start.",
        )
    print(f"Model: {args.model_dir}\nSource: {source}\nOutput: {output}\nFrames: {frames} at 24 fps\nPrompt: {prompt}")
    if args.execute:
        generate(args.model_dir, source, output, prompt, frames, steps)


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print(f"Error: {error}", file=sys.stderr)
        raise SystemExit(1)
