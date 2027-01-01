"""Checks a photo, shrinks it and drops everything except the pixels. Nothing is written to disk."""
import io
import threading
import warnings

from PIL import Image, ImageOps

MAX_SIDE = 1024
# Set from measured memory, so that one photo can't exhaust a 512 MiB instance. MPO is a JPEG with extra pictures.
MAX_PIXELS = {"JPEG": 50_000_000, "MPO": 50_000_000, "PNG": 12_600_000, "WEBP": 8_500_000}
MAX_PROGRESSIVE = 25_000_000
_one_at_a_time = threading.Semaphore(1)  # decoding is what uses memory


class BadImage(ValueError):
    pass


def clean_photo(data: bytes, max_side: int = MAX_SIDE) -> bytes:
    try:
        with _one_at_a_time, warnings.catch_warnings():
            warnings.simplefilter("ignore")
            with Image.open(io.BytesIO(data), formats=("JPEG", "PNG", "WEBP")) as image:
                pixels = image.width * image.height
                if pixels > MAX_PIXELS[image.format] or min(image.size) < 32 or (image.info.get("progressive") and pixels > MAX_PROGRESSIVE):
                    raise BadImage("size")
                if image.format in ("JPEG", "MPO"):
                    image.draft("RGB", (max_side, max_side))  # decodes large photos at a reduced size
                if image.mode == "P":
                    image = image.convert("RGB")
                image.thumbnail((max_side, max_side))  # first, so every later copy is small
                picture = ImageOps.exif_transpose(image).convert("RGB")
            # A new image has no EXIF, location, comments or colour profile to carry over.
            clean = Image.new("RGB", picture.size)
            clean.paste(picture)
            out = io.BytesIO()
            clean.save(out, "JPEG", quality=82, optimize=True)
            return out.getvalue()
    except BadImage:
        raise
    except Exception as exc:  # Pillow raises many types for damaged files
        raise BadImage(type(exc).__name__) from None
