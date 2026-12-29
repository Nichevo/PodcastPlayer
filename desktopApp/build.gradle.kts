import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
}

// The Windows PC helper: transcribes the phone's Up Next on the PC's graphics card and
// sends the transcripts back through Dropbox. Shares its logic with the phone through :shared.
kotlin {
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    sourceSets {
        // The ebook reader is the same code as in the books app.
        jvmMain { kotlin.srcDir(rootDir.resolve("readerUi/src")); resources.srcDir(rootDir.resolve("readerUi/assets")) }
        jvmMain.dependencies {
            implementation(project(":shared"))
            implementation(compose.desktop.currentOs)
            implementation(libs.compose.mp.material3)
            implementation(libs.kotlinx.coroutines.swing)
            implementation(libs.onnxruntime)
            // Draws the pages of PDFs. The phone has its own way.
            implementation(libs.pdfbox)
            // Unpacks the voice that reads books aloud.
            implementation(libs.commons.compress)
            // Opens Windows' own windows for choosing files and folders.
            implementation(libs.jna)
        }
        jvmTest.dependencies {
            implementation(libs.kotlin.test)
        }
    }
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
            // jdk.httpserver serves saved videos to the video window on this PC only (127.0.0.1).
            modules("java.net.http", "jdk.crypto.ec", "jdk.httpserver")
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

// The app's folder during tests, so that they never touch the real one.
tasks.withType<Test> {
    environment("LOCALAPPDATA", layout.buildDirectory.dir("test-data").get().asFile.path)
}
