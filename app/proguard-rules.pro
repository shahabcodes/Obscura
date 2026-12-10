# Project-specific R8 rules. Library rules arrive through consumer files.

# SQLCipher is reached through JNI; its classes must keep their names.
-keep class net.zetetic.database.** { *; }
-dontwarn net.zetetic.database.**

# LiteRT (TensorFlow Lite) runs the on-device "Find similar" model; its native code looks up
# Java classes by name.
-keep class org.tensorflow.lite.** { *; }
-dontwarn org.tensorflow.lite.**
