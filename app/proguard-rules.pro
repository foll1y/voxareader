# Keep Room, Kotlinx Serialization, and sherpa-onnx classes when minification is enabled
-keepattributes *Annotation*
-keep class com.voxareader.app.data.backup.** { *; }
-keep class com.k2fsa.sherpa.onnx.** { *; }
