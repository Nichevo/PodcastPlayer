# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class app.podcastplayer.core.** {
    *** Companion;
}
-keepclasseswithmembers class app.podcastplayer.core.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Widget button handlers are created by class name.
-keep class * implements androidx.glance.appwidget.action.ActionCallback { <init>(); }

# ONNX Runtime's native code looks its Java classes up by name.
-keep class ai.onnxruntime.** { *; }
