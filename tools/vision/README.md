# How the photo networks were made

The app ships two networks in [`app/src/main/assets/models`](../../app/src/main/assets/models). You only need this folder to
rebuild or score them. Building the app does not use it.

| File | Job | Source |
|---|---|---|
| `segmenter.onnx` | Outlines the item under a tap | MediaPipe Magic Touch, converted only |
| `clothing.onnx` | Names a crop: top, layer, bottom, dress, footwear, accessory or not clothing | MobileNetV3-Small, trained further here |

Credits and licences: [`NOTICE.txt`](../../app/src/main/assets/models/NOTICE.txt). Photos are downloaded from Open Images to
your computer and are never committed.

```bash
python3 -m venv .venv && .venv/bin/pip install -r tools/vision/requirements.txt
```

```bash
.venv/bin/python tools/vision/fetch.py work
```

```bash
.venv/bin/python tools/vision/train.py work
```

```bash
curl -o work/magic_touch.tflite https://storage.googleapis.com/mediapipe-models/interactive_segmenter/magic_touch/float32/1/magic_touch.tflite
```

```bash
.venv/bin/python tools/vision/convert.py work/clothing.keras work/magic_touch.tflite app/src/main/assets/models
```

To score the shipped files with the app's own Kotlin code:

```bash
.venv/bin/python tools/vision/make_eval.py work && WARDROBE_EVAL=$PWD/work/eval ./gradlew :core:test --tests '*VisionTest*'
```

The numbers appear in `core/build/test-results/test` on lines that start with `EVAL`.

These scripts are a tidied version of the ones that made the shipped network. Random sampling means a rebuild will be close
to it, not identical. [`docs/verification.md`](../../docs/verification.md) says which parts of the tidied version were run.
