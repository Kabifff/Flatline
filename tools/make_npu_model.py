"""Builds app/src/npu/assets/npu_int8.tflite: a MobileNet-style int8 network with fixed random weights.

It measures speed, not accuracy, so it needs no training data. Needs: pip install tensorflow-cpu
"""
import os
import numpy as np
import tensorflow as tf

tf.keras.utils.set_random_seed(7)
L = tf.keras.layers
x = i = L.Input((224, 224, 3), batch_size=1)


def conv(x, ch, k, s=1):
    return L.ReLU(6.0)(L.BatchNormalization()(L.Conv2D(ch, k, s, "same", use_bias=False)(x)))


x = conv(x, 32, 3, 2)
for ch, s, n in [(32, 1, 1), (48, 2, 2), (64, 2, 3), (128, 2, 4), (192, 1, 3), (256, 2, 3)]:
    for j in range(n):
        y = conv(x, x.shape[-1] * 4, 1)
        y = L.ReLU(6.0)(L.BatchNormalization()(L.DepthwiseConv2D(3, s if j == 0 else 1, "same", use_bias=False)(y)))
        y = L.BatchNormalization()(L.Conv2D(ch, 1, use_bias=False)(y))
        x = L.Add()([x, y]) if j else y
x = L.Dense(1000)(L.GlobalAveragePooling2D()(x))
rng = np.random.default_rng(7)
c = tf.lite.TFLiteConverter.from_keras_model(tf.keras.Model(i, x))
c.optimizations = [tf.lite.Optimize.DEFAULT]
c.representative_dataset = lambda: ([rng.random((1, 224, 224, 3), np.float32)] for _ in range(8))
c.target_spec.supported_ops = [tf.lite.OpsSet.TFLITE_BUILTINS_INT8]
c.inference_input_type = c.inference_output_type = tf.int8
out = os.path.join(os.path.dirname(__file__), "../app/src/npu/assets/npu_int8.tflite")
data = c.convert()
open(out, "wb").write(data)
t = tf.lite.Interpreter(model_content=data)
t.allocate_tensors()
t.invoke()
print(len(data), "bytes", t.get_input_details()[0]["shape"], t.get_output_details()[0]["shape"])
