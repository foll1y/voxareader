# Keep Room, Kotlinx Serialization, and sherpa-onnx classes when minification is enabled
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-keep class com.voxareader.app.data.backup.** { *; }
-keep class com.k2fsa.sherpa.onnx.** { *; }

# Keep kotlinx.serialization serializers and companions
-keepclassmembers class kotlinx.serialization.json.** { *; }
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}
-if @kotlinx.serialization.Serializable class ** {
    static **$* *;
}
-keepclassmembers class <2>$<3> {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class com.voxareader.app.tts.GoogleCloudTtsEngine$* { *; }
-keep class com.voxareader.app.ui.webview.WebViewPagePayload { *; }
