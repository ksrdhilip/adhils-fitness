#!/usr/bin/env python3
"""Make a review-only two-angle press clip from licensed real workout footage.

The source is filmed motion. All image processing runs locally. This is a
prototype for visual review, not a form-certified or production asset.
"""

import argparse
import os
import subprocess
from pathlib import Path

import cv2
import numpy as np
from PIL import Image
from rembg import new_session, remove

from faceswap import get_source_face, init_swapper


SIZE = (1300, 700)
CROPS = ((330, 8, 650, 350), (330, 362, 650, 350))


def style_clothing(frame: np.ndarray, person_mask: np.ndarray, angle: int) -> np.ndarray:
    hsv = cv2.cvtColor(frame, cv2.COLOR_BGR2HSV)
    green = cv2.inRange(hsv, (35, 5, 25), (125, 255, 175)).astype(np.float32) / 255
    badge = cv2.inRange(hsv, (16, 105, 65), (35, 255, 255)).astype(np.float32) / 255
    yy, xx = np.indices(green.shape)
    # The source outfit is olive green. Keep skin, weights, shoes, and bench.
    garment_area = ((yy > 165) & (yy < 595) & (xx > (385 if angle == 0 else 505)) &
                    (xx < (875 if angle == 0 else 885))).astype(np.float32)
    strength = cv2.GaussianBlur(np.maximum(green, badge) * garment_area *
                               (person_mask > 0.25), (5, 5), 0)
    gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY).astype(np.float32)
    black_fabric = np.repeat((gray * 0.30 + 7)[..., None], 3, axis=2)
    return np.clip(frame * (1 - strength[..., None]) + black_fabric * strength[..., None], 0, 255).astype(np.uint8)


def prepare_head(path: Path, app, segmenter):
    image = cv2.imread(str(path))
    if image is None:
        raise RuntimeError(f"Could not load head reference: {path}")
    faces = app.get(image)
    if not faces:
        raise RuntimeError(f"No face in head reference: {path}")
    face = max(faces, key=lambda f: (f.bbox[2] - f.bbox[0]) * (f.bbox[3] - f.bbox[1]))
    mask = np.asarray(remove(Image.fromarray(cv2.cvtColor(image, cv2.COLOR_BGR2RGB)),
                             session=segmenter, only_mask=True), dtype=np.float32) / 255
    x0, y0, x1, y1 = face.bbox
    width, height = x1 - x0, y1 - y0
    oval = np.zeros(mask.shape, np.uint8)
    center = (int((x0 + x1) / 2), int((y0 + y1) / 2 - 0.12 * height))
    cv2.ellipse(oval, center, (int(width * 0.9), int(height * 0.86)),
                0, 0, 360, 255, -1)
    mask *= cv2.GaussianBlur(oval.astype(np.float32) / 255, (0, 0), 5)
    return image, mask, face


def paste_head(target: np.ndarray, target_face, prepared_head) -> np.ndarray:
    source, mask, source_face = prepared_head
    matrix, _ = cv2.estimateAffinePartial2D(source_face.kps, target_face.kps,
                                            method=cv2.LMEDS)
    if matrix is None:
        return target
    size = (target.shape[1], target.shape[0])
    warped = cv2.warpAffine(source, matrix, size, flags=cv2.INTER_LINEAR)
    alpha = cv2.warpAffine(mask, matrix, size, flags=cv2.INTER_LINEAR)
    alpha = np.clip(alpha, 0, 1)[..., None]
    return np.clip(target * (1 - alpha) + warped * alpha, 0, 255).astype(np.uint8)


def make_panel(frame: np.ndarray, angle: int, app, swapper, source_face,
               segmenter, last_face, head):
    x, y, w, h = CROPS[angle]
    crop = cv2.resize(frame[y:y + h, x:x + w], SIZE, interpolation=cv2.INTER_LANCZOS4)
    raw_crop = crop.copy()
    mask_image = remove(Image.fromarray(cv2.cvtColor(crop, cv2.COLOR_BGR2RGB)),
                        session=segmenter, only_mask=True)
    person_mask = np.asarray(mask_image, dtype=np.float32) / 255
    person_mask = cv2.GaussianBlur(person_mask, (0, 0), 0.8)
    crop = style_clothing(crop, person_mask, angle)
    faces = app.get(crop)
    detected = max(faces, key=lambda f: (f.bbox[2] - f.bbox[0]) * (f.bbox[3] - f.bbox[1])) if faces else None
    face = detected or last_face
    if face is not None:
        crop = swapper.get(crop, face, source_face, paste_back=True)
        if head is not None:
            crop = paste_head(crop, face, head)
    alpha = person_mask.copy()
    raw_hsv = cv2.cvtColor(raw_crop, cv2.COLOR_BGR2HSV)
    if angle == 1:
        # A bright red wall accessory behind the filmed actor is otherwise
        # mistakenly carried into the new gym as a floating object.
        hsv = raw_hsv
        red = (((hsv[..., 0] >= 165) | (hsv[..., 0] <= 8)) &
               (hsv[..., 1] > 95) & (hsv[..., 2] > 45)).astype(np.uint8)
        region = np.zeros(red.shape, np.uint8)
        region[70:230, 545:690] = 1
        red = cv2.dilate(red * region, np.ones((5, 5), np.uint8))
        alpha *= (1 - red)
        accessory = np.zeros(red.shape, np.uint8)
        accessory[95:215, 570:670] = 1
        accessory *= (hsv[..., 2] < 95).astype(np.uint8)
        alpha *= (1 - cv2.GaussianBlur(accessory.astype(np.float32), (0, 0), 1.0))
    alpha = np.clip(alpha, 0, 1)[..., None]
    # Retain the filmed room geometry and equipment, but bring the beige room
    # into the app's charcoal palette. This also preserves weights missed by
    # the person segmentation model as part of the darkened source image.
    gray = cv2.cvtColor(raw_crop, cv2.COLOR_BGR2GRAY).astype(np.float32)
    vertical = np.linspace(0.23, 0.68, gray.shape[0], dtype=np.float32)[:, None]
    dark = np.clip(gray * vertical, 0, 255).astype(np.uint8)
    dark_room = cv2.merge((dark, dark, dark))
    composed = np.clip(crop * alpha + dark_room * (1 - alpha), 0, 255).astype(np.uint8)
    return cv2.resize(composed, (720, 388), interpolation=cv2.INTER_AREA), face


def assemble(front: np.ndarray, side: np.ndarray) -> np.ndarray:
    canvas = np.full((860, 720, 3), (24, 18, 16), np.uint8)
    canvas[42:430] = front
    canvas[472:860] = side
    cv2.putText(canvas, "FRONT VIEW", (18, 31), cv2.FONT_HERSHEY_SIMPLEX, 0.8,
                (255, 255, 255), 2, cv2.LINE_AA)
    cv2.putText(canvas, "SIDE VIEW", (18, 461), cv2.FONT_HERSHEY_SIMPLEX, 0.8,
                (255, 255, 255), 2, cv2.LINE_AA)
    return canvas


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, required=True)
    parser.add_argument("--source-face", type=Path, required=True)
    parser.add_argument("--source-side-face", type=Path)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--preview-frame", type=int)
    parser.add_argument("--stride", type=int, default=1, help="Use every Nth source frame")
    parser.add_argument("--max-frames", type=int, help="Maximum output frames")
    parser.add_argument("--start", type=float, default=0, help="Start time in seconds")
    parser.add_argument("--end", type=float, help="End time in seconds")
    args = parser.parse_args()
    if args.stride < 1:
        parser.error("--stride must be at least 1")
    for path in (args.input, args.source_face):
        if not path.is_file():
            parser.error(f"Missing file: {path}")
    os.environ.setdefault("U2NET_HOME", "/private/tmp/adhils-u2net")
    app, swapper = init_swapper()
    source_face = get_source_face(app, str(args.source_face))
    segmenter = new_session("u2net_human_seg")
    heads = [prepare_head(args.source_face, app, segmenter),
             prepare_head(args.source_side_face, app, segmenter)
             if args.source_side_face else None]
    cap = cv2.VideoCapture(str(args.input))
    if not cap.isOpened():
        raise RuntimeError("Could not open input video")
    fps = cap.get(cv2.CAP_PROP_FPS) / args.stride
    if args.start > 0:
        cap.set(cv2.CAP_PROP_POS_MSEC, args.start * 1000)
    if args.preview_frame is not None:
        cap.set(cv2.CAP_PROP_POS_FRAMES, args.preview_frame)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    encoder = None
    if args.preview_frame is None:
        encoder = subprocess.Popen([
            "ffmpeg", "-y", "-hide_banner", "-loglevel", "error", "-f", "rawvideo",
            "-pix_fmt", "bgr24", "-s", "720x860", "-r", str(fps), "-i", "-",
            "-an", "-c:v", "libx264", "-crf", "19", "-preset", "fast",
            "-pix_fmt", "yuv420p", "-movflags", "+faststart", str(args.output),
        ], stdin=subprocess.PIPE)
    last_faces = [None, None]
    count = 0
    source_index = 0
    try:
        while True:
            if args.end is not None and cap.get(cv2.CAP_PROP_POS_MSEC) >= args.end * 1000:
                break
            ok, frame = cap.read()
            if not ok:
                break
            if args.preview_frame is None and source_index % args.stride:
                source_index += 1
                continue
            source_index += 1
            panels = []
            for angle in (0, 1):
                panel, last_faces[angle] = make_panel(
                    frame, angle, app, swapper, source_face, segmenter,
                    last_faces[angle], heads[angle],
                )
                panels.append(panel)
            result = assemble(*panels)
            if encoder:
                encoder.stdin.write(result.tobytes())
            else:
                if not cv2.imwrite(str(args.output), result):
                    raise RuntimeError("Could not save preview")
                break
            count += 1
            if count % 30 == 0:
                print(f"Processed {count} frames", flush=True)
            if args.max_frames and count >= args.max_frames:
                break
    finally:
        cap.release()
        if encoder:
            encoder.stdin.close()
            if encoder.wait() != 0:
                raise RuntimeError("ffmpeg encoding failed")
    print(f"Saved {args.output}")


if __name__ == "__main__":
    main()
