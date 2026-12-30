"""Converts both networks to half-size ONNX files: convert.py clothing.keras magic_touch.tflite app/src/main/assets/models"""
import sys

import numpy as np
import onnx
import onnxruntime
import tensorflow as tf
import tf2onnx
from onnxconverter_common import float16


def save(model, path):
    small = float16.convert_float_to_float16(model, keep_io_types=True, disable_shape_infer=False)
    onnx.save(small, path)
    full, half = (onnxruntime.InferenceSession(m.SerializeToString()) for m in (model, small))
    feed = full.get_inputs()[0]
    x = np.random.default_rng(1).random(feed.shape, np.float32) * (255 if feed.shape[-1] == 3 else 1)
    print(path, "largest change from halving:", abs(full.run(None, {feed.name: x})[0] - half.run(None, {feed.name: x})[0]).max())


keras, tflite, out = sys.argv[1:4]
network = tf.keras.models.load_model(keras)
signature = [tf.TensorSpec((1, 224, 224, 3), tf.float32, name="image")]
call = tf.function(lambda image: network(image, training=False), input_signature=signature)
save(tf2onnx.convert.from_function(call, input_signature=signature, opset=17)[0], f"{out}/clothing.onnx")
save(tf2onnx.convert.from_tflite(tflite, opset=17)[0], f"{out}/segmenter.onnx")
