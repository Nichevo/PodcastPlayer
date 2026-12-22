import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

// Platform-independent core: feed and OPML parsing, queue, download and storage rules,
// playback event model. Android consumes the JVM target; iOS targets can be added later.
kotlin {
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
            api(libs.kotlinx.serialization.json)
        }
        jvmMain.dependencies {
            // Same classes in the Android and desktop builds of ONNX Runtime; each app adds its own.
            compileOnly(libs.onnxruntime)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
    }
}
