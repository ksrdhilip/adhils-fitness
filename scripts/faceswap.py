import os
import sys
import cv2
import insightface
from insightface.app import FaceAnalysis

def init_swapper(model_path=".models/inswapper_128.onnx", det_size=(640, 640)):
    print(f"Loading FaceAnalysis (buffalo_l)...")
    app = FaceAnalysis(name='buffalo_l', providers=['CPUExecutionProvider'])
    app.prepare(ctx_id=-1, det_size=det_size)
    
    print(f"Loading Inswapper model from {model_path}...")
    if not os.path.exists(model_path):
        raise FileNotFoundError(f"Model file not found: {model_path}")
    swapper = insightface.model_zoo.get_model(model_path, download=False, check_hash=False, providers=['CPUExecutionProvider'])
    return app, swapper

def get_source_face(app, source_img_path):
    img = cv2.imread(source_img_path)
    if img is None:
        raise ValueError(f"Could not read source image: {source_img_path}")
    faces = app.get(img)
    if not faces:
        raise ValueError(f"No faces detected in source image: {source_img_path}")
    # Return face with largest bbox if multiple
    faces = sorted(faces, key=lambda x: (x.bbox[2]-x.bbox[0]) * (x.bbox[3]-x.bbox[1]), reverse=True)
    return faces[0]

def swap_face_in_image(app, swapper, source_face, target_img_path, output_path):
    img = cv2.imread(target_img_path)
    if img is None:
        raise ValueError(f"Could not read target image: {target_img_path}")
    
    target_faces = app.get(img)
    if not target_faces:
        print(f"Warning: No faces detected in target image {target_img_path}")
        cv2.imwrite(output_path, img)
        return output_path
    
    res = img.copy()
    for face in target_faces:
        res = swapper.get(res, face, source_face, paste_back=True)
    
    cv2.imwrite(output_path, res)
    return output_path

def swap_face_in_video(app, swapper, source_face, input_video_path, output_video_path, max_frames=None):
    cap = cv2.VideoCapture(input_video_path)
    if not cap.isOpened():
        raise ValueError(f"Could not open video {input_video_path}")
    
    fps = cap.get(cv2.CAP_PROP_FPS) or 30.0
    width = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH))
    height = int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
    total_frames = int(cap.get(cv2.CAP_PROP_FRAME_COUNT))
    
    print(f"Processing video {input_video_path}: {width}x{height} @ {fps:.1f}fps, {total_frames} frames")
    
    # Write to temp avi or mp4
    fourcc = cv2.VideoWriter_fourcc(*'mp4v')
    out = cv2.VideoWriter(output_video_path, fourcc, fps, (width, height))
    
    frame_idx = 0
    while cap.isOpened():
        ret, frame = cap.read()
        if not ret:
            break
        
        target_faces = app.get(frame)
        if target_faces:
            for face in target_faces:
                frame = swapper.get(frame, face, source_face, paste_back=True)
        
        out.write(frame)
        frame_idx += 1
        if frame_idx % 30 == 0:
            print(f"Processed frame {frame_idx}/{total_frames}...")
        if max_frames and frame_idx >= max_frames:
            break
            
    cap.release()
    out.release()
    print(f"Completed video swap: {output_video_path} ({frame_idx} frames)")
    return output_video_path

if __name__ == "__main__":
    if len(sys.argv) < 4:
        print("Usage: python faceswap.py <source_face> <target_img_or_video> <output_path>")
        sys.exit(1)
    
    src = sys.argv[1]
    tgt = sys.argv[2]
    out = sys.argv[3]
    
    app, swapper = init_swapper()
    src_face = get_source_face(app, src)
    
    if tgt.lower().endswith(('.mp4', '.mov', '.avi')):
        swap_face_in_video(app, swapper, src_face, tgt, out)
    else:
        swap_face_in_image(app, swapper, src_face, tgt, out)
