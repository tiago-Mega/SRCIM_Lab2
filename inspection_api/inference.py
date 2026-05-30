from ultralytics import YOLO

import numpy as np
import cv2
import os

# Load model once at startup — NOT per request (expensive!)
BASE_DIR = os.path.dirname(os.path.abspath(__file__))
model = YOLO(os.path.join(BASE_DIR, "best.pt"))

def run_inference(image_bytes: bytes) -> dict:
    """
    Runs YOLOv8 inference on raw image bytes.
    Returns a structured dict with status and defect list.
    """
    # Decode bytes → numpy array → OpenCV image
    nparr = np.frombuffer(image_bytes, np.uint8)
    img = cv2.imdecode(nparr, cv2.IMREAD_COLOR)

    if img is None:
        raise ValueError("Could not decode image. Check the file format.")

    img_h, img_w = img.shape[:2]
    results = model.predict(img, conf=0.4, verbose=False)[0]  # conf threshold = 0.4

    if len(results.boxes) == 0:
        return {
            "status": "OK",
            "defects": [],
            "image_width": img_w,
            "image_height": img_h
        }

    defects = []
    for box in results.boxes:
        x1, y1, x2, y2 = box.xyxy[0].tolist()
        cx = (x1 + x2) / 2
        cy = (y1 + y2) / 2
        defects.append({
            "x1": round(x1, 2),
            "y1": round(y1, 2),
            "x2": round(x2, 2),
            "y2": round(y2, 2),
            "x_center": round(cx, 2),
            "y_center": round(cy, 2),
            "confidence": round(float(box.conf[0]), 4),
            "class_id": int(box.cls[0]),
            "class_name": model.names[int(box.cls[0])]
        })

    return {
        "status": "NOK",
        "defects": defects,
        "image_width": img_w,
        "image_height": img_h
    }