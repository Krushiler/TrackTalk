import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
import org.gradle.api.plugins.ExtensionAware
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary) apply false
    alias(libs.plugins.kotlinSerialization)
}

val serverOnly = providers.gradleProperty("serverOnly").isPresent
if (!serverOnly) {
    apply(plugin = "com.android.kotlin.multiplatform.library")
}

kotlin {
    jvm()
    if (!serverOnly) {
        iosArm64()
        iosSimulatorArm64()
        js {
            browser()
        }
        @OptIn(ExperimentalWasmDsl::class)
        wasmJs {
            browser()
        }
        (this as ExtensionAware).extensions.configure<KotlinMultiplatformAndroidLibraryTarget>("android") {
            namespace = "top.krushiler.tracktalk.core"
            compileSdk = libs.versions.android.compileSdk.get().toInt()
            minSdk = libs.versions.android.minSdk.get().toInt()
            compilerOptions {
                jvmTarget = JvmTarget.JVM_11
            }
            androidResources {
                enable = true
            }
            withHostTest {
                isIncludeAndroidResources = true
            }
        }
    }
    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
    }
}
