# Lab 2 – Worksheet 1: Building Automated Inspection with Deep Learning (YOLOv8)

**Course:** Robotic Systems and CIM 2025/2026 — Universidade Nova de Lisboa, FCT  
**Platform:** Google Colaboratory (T4 GPU)  
**Objective:** Train a YOLOv8 object detection model to automatically identify and localise defects in manufactured products using transfer learning.

---

## Prerequisites

- A Google account (to access Google Colab)
- Docker installed on your local machine ([install guide](https://docs.docker.com/get-docker/))
- The raw dataset images downloaded from the course Google Drive link

---

## Overview of Steps

| Step | Task |
|------|------|
| 1 | Set up Label Studio with Docker |
| 2 | Label the images with bounding boxes |
| 3 | Export the labelled dataset and upload to Colab |
| 4 | Prepare the dataset folder structure (80/20 split) |
| 5 | Train the YOLOv8 model |
| 6 | Run inference and display results |

---

## Step 1 — Set Up Label Studio (Local Machine)

Label Studio is used to annotate images with bounding boxes. The recommended setup uses Docker.

**Run the following command in your terminal:**

```bash
# Windows (Command Line cmd)
docker run -it -p 8080:8080 -e DATA_UPLOAD_MAX_NUMBER_FILES=10000 -v %cd%/mydata:/label-studio/data heartexlabs/label-studio:latest label-studio --log-level DEBUG
```

Once running, open your browser and navigate to:
```
http://localhost:8080
```

---

## Step 2 — Label the Images

1. Click **Create** to make a new project and import all dataset images via the **Data Import** tab (drag and drop).
2. Go to **Labelling Setup** → select **Object Detection with Bounding Boxes**.
3. Delete all existing labels and create one label named exactly: `defect`
4. For each image:
   - Press `1` to activate the `defect` label
   - Draw a bounding box over any visible gap defect
   - Click **Submit**
   - If no defect is visible, submit without drawing any box

> **Tip:** Tight, accurate bounding boxes directly around the defect gap improve model performance.

---

## Step 3 — Export Dataset and Upload to Colab

1. From the project overview page, click **Export** (top right).
2. Select **YOLO format** and download as a `.zip` named `scrim_yolo_dataset.zip`.
3. Open [Google Colab](https://colab.research.google.com), create a new notebook.
4. Change runtime: **Runtime → Change runtime type → T4 GPU**.
5. In the **Files** panel (left sidebar 📁), drag and drop `scrim_yolo_dataset.zip` to upload it to `/content/`.

---

## Step 4 — Prepare the Dataset in Colab

Run each of the following cells in order.

### Cell 1 — Install Dependencies

```python
!pip install ultralytics
```

### Cell 2 — Extract and Organise Dataset (80/20 Split)

This cell extracts the zip, cleans any previous run, and splits the data into `train` (80%) and `val` (20%) sets. The final folder structure will be:

```
srcim_yolo_dataset/
├── data/
│   ├── train/
│   │   ├── images/
│   │   └── labels/
│   └── val/
│       ├── images/
│       └── labels/
└── dataset.yaml
```

```python
import os, shutil, random, zipfile, glob

zip_path     = '/content/srcim_yolo_dataset.zip'
extract_path = '/tmp/srcim_yolo_dataset'
base_dir     = '/content/srcim_yolo_dataset'

# Delete and recreate clean (prevents file accumulation on re-runs)
if os.path.exists(base_dir):
    shutil.rmtree(base_dir)

for split in ['train', 'val']:
    os.makedirs(f'{base_dir}/data/{split}/images', exist_ok=True)
    os.makedirs(f'{base_dir}/data/{split}/labels', exist_ok=True)

# Extract the zip
with zipfile.ZipFile(zip_path, 'r') as z:
    z.extractall(extract_path)

# Find all images recursively (handles any nesting from Label Studio export)
all_images = glob.glob(f'{extract_path}/**/*.jpg', recursive=True) + \
             glob.glob(f'{extract_path}/**/*.png', recursive=True)

print(f"Found {len(all_images)} images")

# 80/20 split
random.shuffle(all_images)
split_idx  = int(0.8 * len(all_images))
train_imgs = all_images[:split_idx]
val_imgs   = all_images[split_idx:]

for split, files in [('train', train_imgs), ('val', val_imgs)]:
    for img_path in files:
        img_file = os.path.basename(img_path)
        lbl_file = os.path.splitext(img_file)[0] + '.txt'
        lbl_matches = glob.glob(f'{extract_path}/**/{lbl_file}', recursive=True)

        shutil.copy(img_path, f'{base_dir}/data/{split}/images/{img_file}')
        if lbl_matches:
            shutil.copy(lbl_matches[0], f'{base_dir}/data/{split}/labels/{lbl_file}')

print("Dataset prepared!")
print(f"Train: {len(train_imgs)} images | Val: {len(val_imgs)} images")
```

### Cell 3 — Create `dataset.yaml`

This file tells YOLO where the data is and what classes to detect.

```python
yaml_content = f"""path: {base_dir}
train: data/train/images
val: data/val/images

nc: 1
names: ['defect']
"""

with open(f'{base_dir}/dataset.yaml', 'w') as f:
    f.write(yaml_content)

print("dataset.yaml created!")
```

### Cell 4 — Verify the Split (Optional but Recommended)

```python
import os

for split in ['train', 'val']:
    imgs = os.listdir(f'{base_dir}/data/{split}/images')
    lbls = os.listdir(f'{base_dir}/data/{split}/labels')
    print(f"{split}: {len(imgs)} images, {len(lbls)} labels")
```

---

## Step 5 — Train the Model

This cell loads the pre-trained `yolov26s.pt` weights and fine-tunes them on the SRCIM defect dataset (transfer learning).

```python
from ultralytics import YOLO

# Load the small pre-trained model
model = YOLO('yolov8s.pt')

# Train on the SRCIM dataset
results = model.train(
    data='/content/srcim_yolo_dataset/dataset.yaml',
    epochs=50,
    imgsz=640,
    batch=16,
    name='srcim_defect_detector'
)
```

**Parameter reference:**

| Parameter | Value | Description |
|-----------|-------|-------------|
| `data` | `dataset.yaml` path | Points YOLO to train/val folders and class names |
| `epochs` | `50` | Number of full passes through the training data |
| `imgsz` | `640` | Images are resized to 640×640 pixels |
| `batch` | `16` | Images per iteration; reduce to `8` if GPU runs out of memory |
| `name` | `srcim_defect_detector` | Subfolder name for saving results |

Trained weights are saved at:
```
/content/runs/detect/srcim_defect_detector/weights/best.pt
```

### View Training Curves (Optional)

```python
from IPython.display import Image as IPImage
IPImage('/content/runs/detect/srcim_defect_detector/results.png')
```

---

## Step 6 — Run Inference

Load the trained model and run detection on the validation images.

```python
from ultralytics import YOLO
from IPython.display import display
from PIL import Image

# Load the best trained weights
model = YOLO('/content/runs/detect/srcim_defect_detector/weights/best.pt')

# Run inference on the validation set
results = model.predict(
    source='/content/srcim_yolo_dataset/data/val/images',
    conf=0.25,   # confidence threshold — detections below this are ignored
    save=True    # saves annotated images to runs/detect/predict/
)

# Display results inline in the notebook
for r in results:
    im = Image.fromarray(r.plot())
    display(im)
```

> **Interpreting results:** Each bounding box is labelled `defect` followed by a confidence score (0–1). Scores above `0.5` indicate reliable detections. If boxes are missing, try lowering `conf=0.1`.

---

## Optional Extensions

### A — Oriented Bounding Box (OBB) Model

Train a variant that can detect rotated defects more precisely:

```python
model = YOLO('yolov8s-obb.pt')

results = model.train(
    data='/content/srcim_yolo_dataset/dataset.yaml',
    epochs=50,
    imgsz=640,
    batch=16,
    name='srcim_defect_obb'
)
```

Compare the OBB results against the standard model to evaluate whether rotation-aware detection improves performance on your dataset.

### B — Export the Model

Convert the trained model to a format optimised for deployment:

```python
# Export to ONNX (cross-platform, CPU/GPU)
model.export(format='onnx')

# Export to TensorRT (NVIDIA GPU optimised)
model.export(format='engine')
```

---

## Troubleshooting

| Problem | Cause | Fix |
|---------|-------|-----|
| `Found 0 images` | Images nested deeper than expected in zip | Run the inspection cell to find exact paths |
| Wrong train/val counts | Cell ran twice without cleanup | The `shutil.rmtree` at the top of Cell 2 prevents this — always re-run Cell 2 from scratch |
| CUDA out of memory | Batch size too large for T4 GPU | Reduce `batch=16` to `batch=8` |
| Low confidence scores (<0.3) | Underfitting or poor labels | Increase `epochs` to 100 and review label quality in Label Studio |
| No detections on inference | Confidence threshold too high | Lower `conf=0.25` to `conf=0.1` |

---

## References

- Ultralytics YOLOv8 Documentation: https://docs.ultralytics.com  
- YOLOv8 Train Mode: https://docs.ultralytics.com/modes/train  
- Custom Dataset Format: https://docs.ultralytics.com/yolov5/tutorials/train_custom_data  
- Label Studio Install: https://labelstud.io/guide/install  
- Google Colaboratory: https://colab.research.google.com  

---

*SRCIM Lab 2 – Worksheet 1 | FCT Universidade Nova de Lisboa | 2025/2026*  
*Teaching Staff: Ricardo Silva Peres, André Rocha, José Barata*
