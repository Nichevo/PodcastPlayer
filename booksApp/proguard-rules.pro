# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class app.podcastplayer.** {
    *** Companion;
}
-keepclasseswithmembers class app.podcastplayer.** {
    kotlinx.serialization.KSerializer serializer(...);
}
