#!/usr/bin/env python3
"""Make one local six-second exercise video candidate with NimVideo CogVideoX 2B.

The model files must first be downloaded and hash-verified with
download_nimvideo_model.py. This script does not publish or upload anything.
"""

import argparse
import os
import sys
from pathlib import Path

from generate_exercise_motion import CANDIDATES, SOURCE_FRAMES, catalog_entries, prompt_for


DEFAULT_MODEL_DIR = Path("/private/tmp/adhils-nim-video")


def generate(model_dir: Path, source: Path, output: Path, prompt: str, steps: int) -> None:
    os.environ.setdefault("PYTORCH_ENABLE_MPS_FALLBACK", "1")
    import torch
    from diffusers import CogVideoXImageToVideoPipeline
    from diffusers.utils import export_to_video
    from PIL import Image, ImageOps

    if not torch.backends.mps.is_available():
        raise RuntimeError("PyTorch MPS is unavailable on this Mac")
    required = (
        "model_index.json",
        "text_encoder/model-00001-of-00002.safetensors",
        "text_encoder/model-00002-of-00002.safetensors",
        "transformer/diffusion_pytorch_model.safetensors",
        "vae/diffusion_pytorch_model.safetensors",
    )
    missing = [name for name in required if not (model_dir / name).is_file()]
    if missing:
        raise FileNotFoundError(f"Incomplete model in {model_dir}: {', '.join(missing)}")
    if output.exists():
        raise FileExistsError(f"Candidate already exists: {output}")

    with Image.open(source) as original:
        image = ImageOps.pad(original.convert("RGB"), (720, 480), color=(20, 21, 28))
    pipeline = CogVideoXImageToVideoPipeline.from_pretrained(
        model_dir, torch_dtype=torch.bfloat16, local_files_only=True
    ).to("mps")
    pipeline.vae.enable_tiling()
    pipeline.vae.enable_slicing()
    negative = (
        "wrong exercise, extra limbs, deformed arms or hands, moving feet, "
        "unstable weights, distorted equipment, camera movement, scene change, "
        "frozen pose, slow motion, identity drift, text, watermark"
    )
    video = pipeline(
        image=image,
        prompt=prompt,
        negative_prompt=negative,
        width=720,
        height=480,
        num_frames=49,
        num_inference_steps=steps,
        guidance_scale=6.0,
        use_dynamic_cfg=True,
        generator=torch.Generator(device="cpu").manual_seed(42),
    ).frames[0]
    output.parent.mkdir(parents=True, exist_ok=True)
    export_to_video(video, str(output), fps=8)
    output.with_suffix(".prompt.txt").write_text(prompt + "\n")
    print(f"Saved candidate {output}. Review every movement phase before publishing.")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("exercise_id")
    parser.add_argument("angle", choices=("front", "side"))
    parser.add_argument("--model-dir", type=Path, default=DEFAULT_MODEL_DIR)
    parser.add_argument("--source", type=Path)
    parser.add_argument("--steps", type=int, default=50)
    parser.add_argument("--execute", action="store_true", help="Run local inference")
    args = parser.parse_args()
    entries = catalog_entries()
    if args.exercise_id not in entries:
        parser.error(f"Unknown exercise: {args.exercise_id}")
    if not 10 <= args.steps <= 80:
        parser.error("--steps must be between 10 and 80")
    source = args.source or SOURCE_FRAMES / (
        f"{args.exercise_id}_0.jpg" if args.angle == "front" else f"{args.exercise_id}_side_0.jpg"
    )
    if not source.is_file():
        parser.error(f"Starting image missing: {source}")
    output = CANDIDATES / f"{args.exercise_id}_{args.angle}_nim.mp4"
    prompt = prompt_for(entries[args.exercise_id], args.angle).replace("eight-second", "six-second").replace(
        "Perform two complete, smooth, controlled repetitions at normal human workout speed: "
        "start position, full intended movement, controlled return to start, then repeat.",
        "Perform one complete smooth repetition at normal workout speed: "
        "start position, full intended movement, then controlled return to start.",
    )
    print(f"Model: {args.model_dir}\nSource: {source}\nOutput: {output}\nPrompt: {prompt}", flush=True)
    if args.execute:
        generate(args.model_dir, source, output, prompt, args.steps)


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print(f"Error: {error}", file=sys.stderr)
        raise SystemExit(1)
