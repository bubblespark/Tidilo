"""Make the tiny model that tests run in place of the keyword model. Needs the package onnx.

It has the inputs and the output of the real model (docs/keyword_model.md, section 3) and one 8-bit product:
the score of output k is k + 1 times the id, and 0 where the mask is 0.
"""

from pathlib import Path

import numpy as np
import onnx
from onnx import TensorProto, helper, numpy_helper

TARGET = Path(__file__).resolve().parents[1] / "app/src/androidTest/assets/tiny-keyword-model.onnx"
OUTPUTS = 29

graph = helper.make_graph(
    nodes=[
        helper.make_node("Mul", ["ids", "mask"], ["masked"]),
        helper.make_node("Cast", ["masked"], ["numbers"], to=TensorProto.FLOAT),
        helper.make_node("Unsqueeze", ["numbers", "axis"], ["column"]),
        helper.make_node("DynamicQuantizeLinear", ["column"], ["quantized", "scale", "zero"]),
        helper.make_node("MatMulInteger", ["quantized", "weights", "zero"], ["product"]),
        helper.make_node("Cast", ["product"], ["unscaled"], to=TensorProto.FLOAT),
        helper.make_node("Mul", ["unscaled", "scale"], ["logits"]),
    ],
    name="tiny",
    inputs=[helper.make_tensor_value_info(name, TensorProto.INT64, ["batch", "length"]) for name in ("ids", "mask")],
    outputs=[helper.make_tensor_value_info("logits", TensorProto.FLOAT, ["batch", "length", OUTPUTS])],
    initializer=[
        numpy_helper.from_array(np.array([2], dtype=np.int64), "axis"),
        numpy_helper.from_array(np.arange(1, OUTPUTS + 1, dtype=np.int8).reshape(1, OUTPUTS), "weights"),
    ],
)
model = helper.make_model(graph, opset_imports=[helper.make_opsetid("", 17)], ir_version=8)
onnx.checker.check_model(model)
onnx.save(model, TARGET)
