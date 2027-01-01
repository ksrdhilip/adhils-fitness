import os
import sys
import hashlib
import cv2
from pathlib import Path
from typing import Optional, List, Tuple

PROJECT_ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
MODEL_PATH = os.path.join(PROJECT_ROOT, ".models/inswapper_128.onnx")

def _verify_model_file(path: str) -> bool:
    model_file = Path(path)
    if not model_file.is_file() or model_file.is_symlink():
        return False
    size = model_file.stat().st_size
    if size < 1_000_000 or size > 1_000_000_000:
        return False
    expected_sha256 = os.environ.get("INSWAPPER_SHA256", "").strip().lower()
    if expected_sha256:
        digest = hashlib.sha256()
        with model_file.open("rb") as f:
            for chunk in iter(lambda: f.read(1024 * 1024), b""):
                digest.update(chunk)
        if digest.hexdigest().lower() != expected_sha256:
            print(f"Error: SHA-256 mismatch for {path}")
            return False
    return True

class FaceSwapService:
    def __init__(self):
        self.app = None
        self.swapper = None
        self._init_models()

    def _init_models(self):
        try:
            import insightface
            from insightface.app import FaceAnalysis

            print("Initializing FaceAnalysis (buffalo_l)...")
            self.app = FaceAnalysis(name='buffalo_l', providers=['CPUExecutionProvider'])
            self.app.prepare(ctx_id=-1, det_size=(640, 640))

            if _verify_model_file(MODEL_PATH):
                print(f"Loading Inswapper model from {MODEL_PATH}...")
                self.swapper = insightface.model_zoo.get_model(MODEL_PATH, download=False, check_hash=False, providers=['CPUExecutionProvider'])
            else:
                print(f"Warning: Verified model not found at {MODEL_PATH}")
        except Exception as e:
            print(f"Failed to initialize FaceSwapService: {e}")

    def extract_user_face(self, image_path: str):
        if not self.app or not os.path.exists(image_path):
            return None
        img = cv2.imread(image_path)
        if img is None:
            return None
        faces = self.app.get(img)
        if not faces:
            return None
        # Return largest bounding box
        faces = sorted(faces, key=lambda x: (x.bbox[2]-x.bbox[0]) * (x.bbox[3]-x.bbox[1]), reverse=True)
        return faces[0]

    def swap_face_into_image(self, source_face, target_img_path: str, output_path: str) -> bool:
        if not self.app or not self.swapper or source_face is None:
            return False
        img = cv2.imread(target_img_path)
        if img is None:
            return False
        target_faces = self.app.get(img)
        if not target_faces:
            return False
        res = img.copy()
        for f in target_faces:
            res = self.swapper.get(res, f, source_face, paste_back=True)
        return bool(cv2.imwrite(output_path, res))

    def compose_dark_studio(self, headshot_path: str, reviewed_template_path: str, output_path: str) -> bool:
        """Use a reviewed dark-gym pose/background template and replace only its face.

        The template supplies the exact movement, equipment, attire and background.
        This deliberately fails if a face or the local model cannot be found.
        """
        if not Path(reviewed_template_path).is_file():
            return False
        source_face = self.extract_user_face(headshot_path)
        if source_face is None:
            return False
        Path(output_path).parent.mkdir(parents=True, exist_ok=True)
        return self.swap_face_into_image(source_face, reviewed_template_path, output_path)
