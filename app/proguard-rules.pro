# Preserve source file & line numbers so CrashLogManager stack traces can be
# deobfuscated with the archived R8 mapping.txt.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# sherpa-onnx 2.0.4 ships an empty proguard.txt; libsherpa-onnx-jni.so looks up
# these exact class names, field names/descriptors, native methods, and constructors
# via JNI (FindClass / GetFieldID / GetMethodID) during OfflineTts setup & synthesis.
# Unrelated ASR/VAD/Speaker/Diarization classes in sherpa-onnx are allowed to shrink.
-keep class com.k2fsa.sherpa.onnx.OfflineTts {
    native <methods>;
}
-keep class com.k2fsa.sherpa.onnx.OfflineTtsConfig {
    <fields>;
}
-keep class com.k2fsa.sherpa.onnx.OfflineTtsModelConfig {
    <fields>;
}
-keep class com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig {
    <fields>;
}
-keep class com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig {
    <fields>;
}
-keep class com.k2fsa.sherpa.onnx.OfflineTtsMatchaModelConfig {
    <fields>;
}
-keep class com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig {
    <fields>;
}
-keep class com.k2fsa.sherpa.onnx.OfflineTtsKittenModelConfig {
    <fields>;
}
-keep class com.k2fsa.sherpa.onnx.OfflineTtsPocketModelConfig {
    <fields>;
}
-keep class com.k2fsa.sherpa.onnx.OfflineTtsZipVoiceModelConfig {
    <fields>;
}
-keep class com.k2fsa.sherpa.onnx.GenerationConfig {
    <fields>;
}
-keep class com.k2fsa.sherpa.onnx.GeneratedAudio {
    public <init>(float[], int);
    <fields>;
    native <methods>;
}
