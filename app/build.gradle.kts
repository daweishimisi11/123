import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// 版本号由 CI 注入（tag / run_number），本地构建默认同步为当前目标版本号。
val appVersionCode = providers.gradleProperty("versionCode").orNull?.toIntOrNull() ?: 2
val appVersionName = providers.gradleProperty("versionName").orNull
    ?.takeIf { it.isNotBlank() } ?: "1.2.0"

// 远程站点配置地址；默认指向仓库内的 assets JSON，可用 -PsiteConfigUrl= 覆盖，
// 传空字符串可完全关闭远程刷新。
val siteConfigUrl = providers.gradleProperty("siteConfigUrl").orNull
    ?: "https://raw.githubusercontent.com/daweishimisi11/123/main/app/src/main/assets/site-config.json"
val escapedSiteConfigUrl = siteConfigUrl.replace("\\", "\\\\").replace("\"", "\\\"")

// Release 签名凭据：优先读环境变量（GitHub Actions 等 CI 环境），
// 其次读仓库根目录的 keystore.properties（本地开发，已加入 .gitignore）
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}

fun signingValue(envName: String, propName: String): String? =
    System.getenv(envName)?.takeIf { it.isNotBlank() }
        ?: keystoreProperties.getProperty(propName)?.takeIf { it.isNotBlank() }

val releaseStoreFilePath = signingValue("KEYSTORE_PATH", "storeFile")
// 路径解析：绝对路径（本地 keystore.properties）直接用；
// 相对路径先按仓库根找，再按 app 模块目录找（CI 上 jks 解码在 app/ 下）
val releaseStoreFile = releaseStoreFilePath?.let { path ->
    rootProject.file(path).takeIf { it.isFile } ?: file(path).takeIf { it.isFile }
}
val releaseStorePassword = signingValue("KEYSTORE_PASSWORD", "storePassword")
val releaseKeyAlias = signingValue("KEY_ALIAS", "keyAlias")
val releaseKeyPassword = signingValue("KEY_PASSWORD", "keyPassword")
val hasReleaseSigning = releaseStoreFile != null &&
    releaseStorePassword != null &&
    releaseKeyAlias != null &&
    releaseKeyPassword != null

android {
    namespace = "com.av123.video"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        // 独立共存包名：可与正式包 com.av123.video 同机安装、互不覆盖
        applicationId = "com.av123.video.glass"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = appVersionCode
        versionName = appVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "SITE_CONFIG_URL", "\"$escapedSiteConfigUrl\"")
        buildConfigField("boolean", "BENCHMARK_BUILD", "false")
    }

    signingConfigs {
        create("release") {
            if (hasReleaseSigning) {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            // 调试包使用独立包名与版本名后缀：与正式包（release 签名）同时安装、互不覆盖，
            // 便于在保留正式包数据的前提下真机验证新改动。
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }

        release {
            // R8 代码混淆/优化 + 无用资源压缩：本项目无自研反射/JNI 依赖，
            // Jsoup/Media3/Coil 均自带 consumer rules，开启风险低
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // 凭据齐全（本地 keystore.properties 或 CI 环境变量）才启用正式签名
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }

        // Macrobenchmark 专用：release 级优化 + debug 签名，保证可安装且非 debuggable
        create("benchmark") {
            initWith(getByName("release"))
            // 独立包名/版本名：与正式包、调试包同机共存互不影响
            applicationIdSuffix = ".benchmark"
            versionNameSuffix = "-benchmark"
            buildConfigField("boolean", "BENCHMARK_BUILD", "true")
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            isDebuggable = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.all { test ->
            test.testLogging {
                events("failed")
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
            }
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }

    // 仅打包中英文资源，剔除第三方依赖带入的数十种无用语言包
    // AGP 9.4 会直接传给 aapt2 -c，后者不认 "zh-CN"，需使用 Android BCP-47 写法 "b+zh+CN"
    androidResources {
        localeFilters += listOf("zh", "b+zh+CN", "en")
    }

    // 剔除多余元数据与 kotlinx-coroutines 调试探针文件
    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "DebugProbesKt.bin"
            )
        }
    }

    // 把导出的 Room schema 放进 androidTest assets，迁移测试可直接读取
    sourceSets {
        getByName("androidTest").assets.srcDir("$projectDir/schemas")
    }
}

composeCompiler {
    // 纳入不可变数据模型包为稳定类型，减少列表滚动与状态更新时的无效重组
    stabilityConfigurationFiles.add(
        layout.projectDirectory.file("compose_compiler_config.conf")
    )
}

ksp {
    // 导出 Room schema，后续迁移测试与版本演进依赖它
    arg("room.schemaLocation", "$projectDir/schemas")
    // 生成纯 Kotlin 的 Room DAO 实现，配合 KSP 提升类型空安全与编译效率
    arg("room.generateKotlin", "true")
}

dependencies {
    constraints {
        // 对齐主包与 androidTest（espresso-core 3.7.0 / Compose 1.13.0）的 error_prone_annotations 版本
        implementation("com.google.errorprone:error_prone_annotations:2.30.0")
        // 覆盖 Compose BOM 的 1.4.0 约束，使编译期、运行期及 androidTest 与 Haze 抬升的 1.5.0 一致
        implementation("androidx.compose.material3:material3:${libs.versions.material3.get()}")
        implementation("androidx.compose.material3:material3-android:${libs.versions.material3.get()}")
    }

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.fragment.ktx)

    // Jetpack Compose + Material 3
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    // XML 层 MD3 主题（Theme.Material3.DayNight.NoActionBar）
    implementation(libs.material.components)
    implementation(libs.androidx.navigation.compose)
    debugImplementation(libs.androidx.ui.tooling)

    // 本地存储：用户偏好（DataStore）
    implementation(libs.androidx.datastore.preferences)

    // 应用锁：生物识别 / 设备凭据
    implementation(libs.androidx.biometric)

    implementation(libs.kotlinx.coroutines.android)

    // Room：观看历史 / 收藏 / 搜索词 / 首页与列表页磁盘缓存
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // JSON 序列化（Room 缓存字段、站点选择器远程配置、播放配置解析）
    implementation(libs.kotlinx.serialization.json)

    // 图片加载（视频封面）
    implementation(libs.coil.compose)

    // 液态玻璃与实时背景模糊（Haze 2.3.0）
    implementation(libs.haze)
    implementation(libs.haze.blur)
    implementation(libs.haze.glass)
    implementation(libs.haze.glass.material3)

    // 视频播放：Media3/ExoPlayer 核心 + HLS（m3u8）
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.ui)

    // 网页数据抓取（Jsoup 只负责 HTML 解析，HTTP 传输走统一 OkHttp 客户端）
    implementation(libs.jsoup)
    implementation(libs.okhttp)

    // 隐藏 WebView 的 WebMessageListener 通道（替代 console 文本解析）
    implementation(libs.androidx.webkit)

    // ExoPlayer 分片缓存索引（SimpleCache 的 StandaloneDatabaseProvider）
    implementation(libs.media3.database)

    // 解析器单元测试（Jsoup 为纯 JVM 实现，可直接跑 JUnit）
    testImplementation(libs.junit)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)

    // Room 迁移测试 + Compose 冒烟（真机/模拟器 androidTest）
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.test.manifest)
}
