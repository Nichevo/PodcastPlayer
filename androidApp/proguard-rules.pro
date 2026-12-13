# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class app.podcastplayer.core.** {
    *** Companion;
}
-keepclasseswithmembers class app.podcastplayer.core.** {
    kotlinx.serialization.KSerializer serializer(...);
}
