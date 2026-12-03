plugins {
    alias(libs.plugins.android.test)
}

val benchmarkSuppressErrors = providers.gradleProperty("benchmarkSuppressErrors").orNull

android {
    namespace = "com.av123.video.benchmark"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        if (!benchmarkSuppressErrors.isNullOrBlank()) {
            testInstrumentationRunnerArguments["androidx.benchmark.suppressErrors"] = benchmarkSuppressErrors
        }
    }

    buildTypes {
        create("benchmark") {
            // 测试 APK 自身可调试；目标 app 的 benchmark build type 保持非 debuggable
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.androidx.test.runner)
    implementation(libs.androidx.uiautomator)
    implementation(libs.androidx.benchmark.macro.junit4)
}
