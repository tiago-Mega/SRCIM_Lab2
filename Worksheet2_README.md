# Lab Assignment 2 — Worksheet 2: CPS Integration with AI Inspection

**Course:** Robotic Systems and CIM — 2025/2026  
**Institution:** Universidade Nova de Lisboa — FCT  
**Due Date:** 30/05/2026  
**Groups:** 2 or 3 students

---

## Overview

Worksheet 2 covers the integration of the AI-based defect detection model (trained in Worksheet 1) into the agent-based Cyber-Physical System (CPS) developed in Lab 1. The goal is to close the loop between the YOLO inspection model and the JADE multi-agent manufacturing control system, enabling automated quality decisions and product recovery.

The manufacturing system topology remains unchanged from Lab 1: a job shop with two glue stations (GS1, GS2), two quality control stations (QCS1, QCS2), an AGV for transport, and an operator for pick/drop operations. The new addition is an AI inspection service that evaluates product quality after gluing and triggers a recovery routine when defects are detected.

---

## System Architecture

```
CoppeliaSim (Simulation)
       │
       │  Vision Sensor captures image → saves to ./images/QCSx_latest.jpg
       ▼
SimResourceLibrary (Java)
       │
       │  HTTP POST multipart/form-data (image file)
       ▼
Python Inspection API (Flask/FastAPI) — localhost:5000/inspect
       │
       │  JSON response: { "status": "OK" | "NOK", "defects": [...] }
       ▼
ResourceAgent → ProductAgent
       │
       │  INFORM message: "INSPECTION:OK" | "INSPECTION:NOK:cx,cy,w,h"
       ▼
ProductAgent — Recovery Logic (QualityCheckWithRecoveryBehaviour)
```

---

## Prerequisites

Ensure the following are running **before** launching JADE, in this exact order:

1. **CoppeliaSim** — scene loaded and simulation playing
2. **Python Inspection API** — Flask/FastAPI server running on `localhost:5000`
3. **JADE** — IntelliJ run configuration launched

### Required Software

| Tool | Purpose |
|---|---|
| CoppeliaSim EDU | Manufacturing simulation environment |
| Python 3.x + Flask/FastAPI | AI inspection service |
| Java + JADE | Multi-agent control system |
| Ultralytics YOLOv8 | Defect detection model |

---

## Project Structure

```
project-root/
├── src/
│   ├── Resource/
│   │   ├── ResourceAgent.java          # Propagates inspection result via INFORM
│   │   └── Libraries/
│   │       ├── SimResourceLibrary.java # Calls Python API, stores inspection result
│   │       └── TestResourceLibrary.java
│   ├── Product/
│   │   └── ProductAgent.java           # Recovery logic (QualityCheckWithRecoveryBehaviour)
│   ├── Transport/
│   │   └── TransportAgent.java
│   └── Utilities/
│       └── Constants.java              # Skill IDs (SK_QUALITY_CHECK, SK_GLUE_TYPE_A, etc.)
├── images/
│   ├── QCS1_latest.jpg                 # Written by CoppeliaSim (or manual test image)
│   └── QCS2_latest.jpg
└── api/
    └── app.py                          # Python inspection API
```

---

## JADE Launch Configuration

In IntelliJ's **Run/Debug Configuration → Program Arguments**, use the following (single line, no spaces):

```
-gui GUI:Utilities.ConsoleAgent();GlueStation1:Resource.ResourceAgent(GS1,GS1,SimResourceLibrary,GlueStation1);GlueStation2:Resource.ResourceAgent(GS2,GS2,SimResourceLibrary,GlueStation2);QualityControlStation1:Resource.ResourceAgent(QCS1,QCS1,SimResourceLibrary,QualityControlStation1);QualityControlStation2:Resource.ResourceAgent(QCS2,QCS2,SimResourceLibrary,QualityControlStation2);Operator:Resource.ResourceAgent(Operator,Operator,SimResourceLibrary,Source);Transport:Transport.TransportAgent(AGV,AGV,SimTransportLibrary);Order:Order.OrderAgent(1,0,0)
```

> ⚠️ Agent specifications must be separated by `;` with **no spaces** anywhere — including inside parentheses.

---

## Python Inspection API

Start the Flask server before launching JADE:

```bash
pip install flask ultralytics
python inspection_pi/main.py
```

### Expected Request

`POST http://localhost:5000/inspect`  
Content-Type: `multipart/form-data`  
Body: image file field named `file`

### Expected Response Format

**OK product:**
```json
{ "status": "OK", "defects": [], "image_width": 512, "image_height": 512 }
```

**NOK product:**
```json
{
  "status": "NOK",
  "defects": [
    {
      "x1": 42.03, "y1": 78.51, "x2": 297.53, "y2": 124.3,
      "x_center": 169.78, "y_center": 101.4,
      "confidence": 0.5747, "class_id": 0, "class_name": "defect"
    }
  ],
  "image_width": 512,
  "image_height": 512
}
```

---

## Key Implementation Details

### 1. `SimResourceLibrary.java` — Calling the API

`executeSkill()` detects when `skillID` equals `SK_QUALITY_CHECK` and calls `inspectProduct()`, which:
- Reads the image path for the current station (e.g., `./images/QCS1_latest.jpg`)
- POSTs the image to `localhost:5000/inspect` via `HttpURLConnection`
- Parses the JSON response and stores the result in `lastInspectionResult`
- Falls back to `"OK"` on any connection error (fail-safe)

`parseInspectionResponse()` maps the API's field names to the internal format:

```
"OK"                         → stored as "OK"
NOK with defects             → stored as "NOK:cxNorm,cyNorm,imgW,imgH"
```

Where `cxNorm = x_center / image_width` (normalised to [0..1]).

### 2. `ResourceAgent.java` — Propagating the Result

`prepareResultNotification()` embeds the inspection result in the INFORM message content:

```
Skill: sk_pick, sk_g_a, sk_g_b, sk_drop  →  "Skill executed successfully"
Skill: sk_q_c                             →  "INSPECTION:OK" or "INSPECTION:NOK:0.33,0.20,512,512"
```

### 3. `ProductAgent.java` — Recovery Logic

`handleInform()` parses the INFORM content and stores the result in `lastInspectionResult`.

The `QualityCheckWithRecoveryBehaviour` (a `SequentialBehaviour`) handles the full QC + recovery flow:

```
Step 1: ExecuteSingleSkillBehaviour(sk_q_c)      ← always inspect
Step 2: OneShotBehaviour                          ← check result
         └─ if NOK:
              Step 3: ExecuteSingleSkillBehaviour(glueSkill)   ← re-glue
              Step 4: ExecuteSingleSkillBehaviour(sk_q_c)      ← re-inspect
              Step 5: OneShotBehaviour (log final result)
```

This structure ensures recovery completes **before** `sk_drop` executes.

### 4. Recovery Heuristic — `chooseRecoveryGlueSkill()`

Uses the normalised defect centre coordinates to route the product:

```
cxNorm < 0.5  OR  cyNorm < 0.5  →  SK_GLUE_TYPE_A  (GlueStation1)
otherwise                        →  SK_GLUE_TYPE_C  (GlueStation2)
```

---

## CoppeliaSim Configuration

### Image Path

The Lua script `iPath` variable must match the Java image path exactly. Set it to an **absolute path outside OneDrive** to avoid sync conflicts:

```lua
iPath = 'C:\\Users\\tiago\\SRCIM_images'
```

Update `getQualityImage()` in `SimResourceLibrary.java` to match:

```java
String imagesDir = "C:/Users/tiago/SRCIM_images/";
```

### Disabling Image Overwrite (for test images)

To use manually placed test images, comment out the save call in the Lua script:

```lua
-- sim.saveImage(image, {512, 512}, 0, iPath .. '/QCS1_latest.jpg', -1)
```

The skill execution signal handling is unaffected — CoppeliaSim still responds to `sk_q_c` and returns the completion signal to Java.

### Vision Sensor Handles

```lua
qc1_visionsensorHandle = sim.getObjectHandle('QC1QualityInspection')
qc2_visionsensorHandle = sim.getObjectHandle('QC2QualityInspection')
```

---

## Testing

### With Test Library (no CoppeliaSim required)

Replace `SimResourceLibrary` with `TestResourceLibrary` in the JADE arguments. To test the NOK recovery flow, edit `TestResourceLibrary.inspectProduct()`:

```java
// Force NOK to test recovery:
return "NOK:0.33,0.20,512.0,512.0";

// Force OK to test normal flow:
return "OK";
```

### With Sim Library (full pipeline)

1. Place a NOK test image at `./images/QCS1_latest.jpg`
2. Place an OK test image at `./images/QCS2_latest.jpg`
3. Start CoppeliaSim → start Flask API → launch JADE
4. Expected log for a NOK product:

```
[QCS1] Executing skill: sk_q_c...
[SimLib] Inspection result: NOK:0.33,0.20,512.0,512.0
[Product0] Inspection result: NOK:0.33,0.20,512.0,512.0
[Product0] NOK detected — initiating recovery.
[Product0] ===== Executing skill: sk_g_a =====   ← re-glue at GlueStation1
...
[Product0] ===== Executing skill: sk_q_c =====   ← re-inspect
[SimLib] Inspection result: OK
[Product0] Recovery done. Final: OK
[Product0] ===== Executing skill: sk_drop =====
```

---

## Evaluation Criteria

| Component | Points |
|---|---|
| AI Inspection Model (Worksheet 1) | 10 |
| Python service API implementation and deployment | 3 |
| CPS integration via `SimResourceLibrary` | 2 |
| Recovery logic for defective products | 3 |
| Free-choice feature (Option 1 or Option 2) | 2 |
| **Total** | **20** |

### Free-Choice Options

**Option 1 — ONNX Direct Inference in Java:**  
Export the YOLO model to ONNX format (`model.export(format='onnx')`) and call it directly inside the Java agents without the Python API intermediary.

**Option 2 — Pose-Aware Defect Routing:**  
Detect the product's orientation relative to its default pose and route defects on the top half to GlueStation1 and the remainder to GlueStation2, handling both horizontal and vertical product orientations.

---

## Troubleshooting

| Error | Cause | Fix |
|---|---|---|
| `Connection refused: connect` | Python API not running | Start `python app.py` before JADE |
| `Inspection API error: .\images\QCSx_latest.jpg` | Image file missing or wrong path | Check `getQualityImage()` path matches `iPath` in Lua |
| `Inspection result: NOK:0.0,0.0,0.0,0.0` | JSON field name mismatch | Update `parseInspectionResponse()` to match your API's field names |
| Product skips recovery and goes to `sk_drop` | `addSubBehaviour()` called in wrong parent | Use `QualityCheckWithRecoveryBehaviour` as a nested `SequentialBehaviour` |
| `WARNING: agent specifications must not contain spaces` | Spaces in JADE program arguments | Remove all spaces from the argument string |
| Camera captures empty station | Timing — product not yet in frame | Add `sim.wait(1.0)` in Lua before image capture |

---

## Teaching Staff

| Name | Role | Contact |
|---|---|---|
| Ricardo Silva Peres | Lab | ra.peres@fct.unl.pt |
| André Rocha | Lab | ad.rocha@fct.unl.pt |
| José Barata | Lecture + Lab | jab@uninova.pt |
