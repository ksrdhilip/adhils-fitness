#!/usr/bin/env python3
"""Download the pinned USDA FoodData Central releases into datasets/raw and check their hashes.

Public domain (CC0 1.0). No account or API key is used. Each archive goes to its own folder.
"""
import concurrent.futures, hashlib, json, pathlib, sys, urllib.request, zipfile

ROOT = pathlib.Path(__file__).resolve().parents[2]
MANIFEST = ROOT / "datasets/manifests/usda.json"
RAW = ROOT / "datasets/raw"

def fetch(item):
    target = RAW / f"{item['id']}.zip"
    if not target.exists() or hashlib.sha256(target.read_bytes()).hexdigest() != item["sha256"]:
        partial = target.with_suffix(".part")
        with urllib.request.urlopen(item["url"], timeout=300) as response, partial.open("wb") as out:
            while chunk := response.read(1 << 20):
                out.write(chunk)
        if hashlib.sha256(partial.read_bytes()).hexdigest() != item["sha256"]:
            partial.unlink()
            raise SystemExit(f"{item['id']}: hash mismatch. USDA may have reissued this file; review it before updating the manifest.")
        partial.rename(target)
    folder = RAW / item["id"]
    if not folder.exists():
        with zipfile.ZipFile(target) as archive:
            for name in archive.namelist():
                if name.startswith("/") or ".." in name:
                    raise SystemExit(f"unsafe path in archive: {name}")
            archive.extractall(folder)
    return item["id"]

def main():
    RAW.mkdir(parents=True, exist_ok=True)
    items = json.loads(MANIFEST.read_text())["datasets"]
    with concurrent.futures.ThreadPoolExecutor() as pool:
        for done in pool.map(fetch, items):
            print("ready:", done)

if __name__ == "__main__":
    sys.exit(main())
