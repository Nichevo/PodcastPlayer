import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
}

// The Windows PC helper: transcribes the phone's Up Next on the PC's graphics card and
// sends the transcripts back through Dropbox. Shares its logic with the phone through :shared.
kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(libs.compose.mp.material3)
    implementation(libs.kotlinx.coroutines.swing)
}

val appVersion = "1.0." + (System.getenv("BUILD_NUMBER") ?: "0")

compose.desktop {
    application {
        mainClass = "app.podcastplayer.pc.MainKt"
        jvmArgs += listOf("-Xmx512m")
        buildTypes.release.proguard { isEnabled.set(false) }
        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "PodcastPlayer"
            packageVersion = appVersion
            description = "PodcastPlayer PC helper"
            // java.net.http for Dropbox and the Whisper server; java.desktop for the window.
            modules("java.net.http", "jdk.crypto.ec")
            windows {
                menu = true
                shortcut = true
                upgradeUuid = "7f6c1f6e-4a52-4f7e-9a39-0f3b2b8d5c21"
            }
        }
    }
}

tasks.withType<Jar> {
    manifest { attributes["Implementation-Version"] = appVersion }
}
