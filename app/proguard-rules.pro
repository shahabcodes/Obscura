# Project-specific R8 rules. Library rules arrive through consumer files.

# SQLCipher is reached through JNI; its classes must keep their names.
-keep class net.zetetic.database.** { *; }
-dontwarn net.zetetic.database.**

# LiteRT (TensorFlow Lite) runs the on-device "Find similar" model; its native code looks up
# Java classes by name.
-keep class org.tensorflow.lite.** { *; }
-dontwarn org.tensorflow.lite.**

# ONNX Runtime (photo search). Its native library looks Java classes up by name
# (OrtException, TensorInfo, NodeInfo, OnnxTensor, ...), so none may be renamed or removed.
# The library's own rules only cover its telemetry classes; without this, search crashes in
# release builds only.
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**
