from fastapi import FastAPI, File, UploadFile, HTTPException
from fastapi.responses import JSONResponse
from fastapi.middleware.cors import CORSMiddleware
from inference import run_inference
import uvicorn

app = FastAPI(
    title="AI Defect Inspection API",
    description="Quality inspection service for SRCIM Lab 2",
    version="1.0.0"
)

# Allow requests from any origin (needed for JADE Java HTTP client)
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["POST", "GET"],
    allow_headers=["*"],
)

# ── Health check ──────────────────────────────────────────────
@app.get("/health")
def health():
    """Simple liveness check — Java client can ping this on startup."""
    return {"status": "online", "model": "YOLOv26 defect detector"}


# ── Main inspection endpoint ──────────────────────────────────
@app.post("/inspect")
async def inspect(file: UploadFile = File(...)):
    """
    Accepts a product image (JPEG/PNG) and returns:
    - status: "OK" or "NOK"
    - defects: list of bounding boxes with center coordinates
    - image dimensions (used for heuristic in the Java agent)
    """
    # Validate content type
    if file.content_type not in ("image/jpeg", "image/png", "image/jpg"):
        raise HTTPException(
            status_code=415,
            detail=f"Unsupported media type: {file.content_type}. Send JPEG or PNG."
        )

    image_bytes = await file.read()

    try:
        result = run_inference(image_bytes)
    except ValueError as e:
        raise HTTPException(status_code=400, detail=str(e))
    except Exception as e:
        raise HTTPException(status_code=500, detail=f"Inference failed: {str(e)}")

    return JSONResponse(content=result)


# ── Entry point ───────────────────────────────────────────────
if __name__ == "__main__":
    uvicorn.run("main:app", host="0.0.0.0", port=5000, reload=False)