@file:OptIn(org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeCacheApi::class)

import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.ReturnValueCheckerMode
import org.jetbrains.kotlin.gradle.plugin.mpp.DisableCacheInKotlinVersion
import org.jetbrains.kotlin.gradle.plugin.mpp.TestExecutable

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    `java-test-fixtures`
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kover)
}

kotlin {
    compilerOptions.freeCompilerArgs.add("-Xexpect-actual-classes")
    jvmToolchain(17)
    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    returnValueCheckerModeForTests = ReturnValueCheckerMode.Disabled

    jvm()
    iosArm64()
    iosSimulatorArm64 {
        binaries.withType<TestExecutable>().configureEach {
            disableNativeCache(
                version = DisableCacheInKotlinVersion.`2_5_0`,
                reason = "Xcode 27.3 cannot resolve debug objects in the cached Kotlin standard library"
            )
        }
    }

    sourceSets {
        commonMain.dependencies {
            // The common transport exposes protocol identifiers and coroutine flows.
            api(project(":sab:protocol"))
            api(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
        jvmMain {
            kotlin.srcDir("src/main/kotlin")
            dependencies {
                implementation(project(":logging"))
                implementation(libs.kotlinx.serialization.json)
            }
        }
        // The JVM fixture compilation retains friend access to SabSession. Only the
        // Android debug app and test consumers request the separate fixture variant.
        named("jvmTestFixtures") {
            kotlin.srcDir("src/testFixtures/kotlin")
            dependencies {
                implementation(project(":sab:protocol"))
                implementation(libs.kotlinx.coroutines.core)
            }
        }
        jvmTest {
            kotlin.srcDir("src/test/kotlin")
            dependencies {
                implementation(libs.junit)
                implementation(libs.turbine)
            }
        }
    }
}

tasks.withType<Test>().configureEach { useJUnit() }

tasks.register("test") {
    group = "verification"
    description = "Runs shared and JVM session tests on the JVM."
    dependsOn("jvmTest")
}
