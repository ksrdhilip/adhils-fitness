#!/usr/bin/env python3
"""Download and verify the free NimVideo I2V model for a local pilot.

Hugging Face supplies the authoritative file manifest and hashes. File bytes
come from a mirror because large Hugging Face transfers stalled on this Mac.
Downloads resume from .partial files and are never loaded before verification.
"""

import argparse
import hashlib
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.parse import quote
from urllib.request import Request, urlopen

from huggingface_hub import HfApi


MODEL_ID = "NimVideo/cogvideox-2b-img2vid"
MIRROR = "https://hf-mirror.com"
DEFAULT_DIR = Path("/private/tmp/adhils-nim-video")
COMPONENTS = ("model_index.json", "scheduler/", "text_encoder/", "tokenizer/", "transformer/", "vae/")


def wanted(name: str) -> bool:
    return name == COMPONENTS[0] or name.startswith(COMPONENTS[1:])


def verify(path: Path, info) -> bool:
    if not path.is_file() or path.stat().st_size != info.size:
        return False
    if info.lfs and info.lfs.sha256:
        digest = hashlib.sha256()
        with path.open("rb") as stream:
            for chunk in iter(lambda: stream.read(4 * 1024 * 1024), b""):
                digest.update(chunk)
        return digest.hexdigest() == info.lfs.sha256
    if info.blob_id:
        digest = hashlib.sha1()
        digest.update(f"blob {info.size}\0".encode())
        with path.open("rb") as stream:
            for chunk in iter(lambda: stream.read(4 * 1024 * 1024), b""):
                digest.update(chunk)
        return digest.hexdigest() == info.blob_id
    raise RuntimeError(f"Official manifest has no hash for {info.rfilename}")


def download(target: Path, info) -> None:
    if verify(target, info):
        print(f"Verified existing {info.rfilename}", flush=True)
        return
    target.parent.mkdir(parents=True, exist_ok=True)
    partial = target.with_name(target.name + ".partial")
    if partial.exists() and partial.stat().st_size > info.size:
        partial.unlink()
    url = f"{MIRROR}/{MODEL_ID}/resolve/main/{quote(info.rfilename)}"
    for attempt in range(8):
        offset = partial.stat().st_size if partial.exists() else 0
        headers = {"Range": f"bytes={offset}-"} if offset else {}
        try:
            with urlopen(Request(url, headers=headers), timeout=120) as response:
                if offset:
                    content_range = response.headers.get("Content-Range", "")
                    if response.status != 206 or not content_range.startswith(f"bytes {offset}-"):
                        raise RuntimeError(f"Mirror did not honor resume range for {info.rfilename}")
                elif response.status not in (200, 206):
                    raise RuntimeError(f"Mirror returned HTTP {response.status} for {info.rfilename}")
                with partial.open("ab" if offset else "wb") as stream:
                    while chunk := response.read(4 * 1024 * 1024):
                        stream.write(chunk)
            if partial.stat().st_size > info.size:
                partial.unlink()
                raise RuntimeError(f"Mirror sent more than {info.size} bytes")
            if partial.stat().st_size < info.size:
                raise RuntimeError(f"Partial size {partial.stat().st_size} != {info.size}")
            if not verify(partial, info):
                partial.unlink()
                raise RuntimeError(f"Hash mismatch for {info.rfilename}")
            partial.rename(target)
            print(f"Verified {info.rfilename} ({info.size / 1e9:.2f} GB)", flush=True)
            return
        except Exception as error:
            print(f"Retry {attempt + 1}/8 for {info.rfilename}: {error}", file=sys.stderr, flush=True)
    raise RuntimeError(f"Could not download and verify {info.rfilename}")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=DEFAULT_DIR)
    parser.add_argument("--jobs", type=int, default=3, help="Concurrent files to download")
    args = parser.parse_args()
    if not 1 <= args.jobs <= 5:
        parser.error("--jobs must be between 1 and 5")
    manifest = HfApi().model_info(MODEL_ID, files_metadata=True)
    files = [info for info in manifest.siblings if wanted(info.rfilename)]
    if len(files) < 10:
        raise RuntimeError("Unexpectedly short official model manifest")
    print(f"Downloading {len(files)} files, {sum(info.size or 0 for info in files) / 1e9:.2f} GB", flush=True)
    # Start the large files first so separate transfers can make progress together.
    files.sort(key=lambda info: info.size or 0, reverse=True)
    with ThreadPoolExecutor(max_workers=args.jobs) as pool:
        list(pool.map(lambda info: download(args.output / info.rfilename, info), files))
    print(f"All model files verified in {args.output}", flush=True)


if __name__ == "__main__":
    main()
