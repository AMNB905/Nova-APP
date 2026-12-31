import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// 签名材料只放本机：local.properties（已 gitignore），其次 Gradle 属性 / ORG_GRADLE_PROJECT_* 环境变量
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun signingProp(name: String): String? =
    (project.findProperty(name) as String?)?.takeIf { it.isNotBlank() }
        ?: localProperties.getProperty(name)?.takeIf { it.isNotBlank() }

android {
    namespace = "com.am.music"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.am.music"
        minSdk = 26
        // 故意对齐参考项目（targetSdk 34）：targetSdk 35/36 上 overlay 悬浮窗的触摸行为
        // 与 34 不同（真机上表现为「看得见但点不动」），先回到 34 验证再决定要不要升。
        targetSdk = 34
        versionCode = 324
        versionName = "0.9.11"

        // 官方签名证书 SHA-256：下载来的包必须由这把钥匙签过才允许交给系统安装器
        buildConfigField(
            "String",
            "UPDATE_SIGN_SHA256",
            "\"33a8bef95a2c25ef003e49ba27a63fd79e136671d58bb405a80c917db301df9c\"",
        )
    }

    signingConfigs {
        create("release") {
            val storePath = signingProp("AMMUSIC_STORE_FILE")
            if (storePath != null) {
                storeFile = rootProject.file(storePath)
                storePassword = signingProp("AMMUSIC_STORE_PASSWORD")
                keyAlias = signingProp("AMMUSIC_KEY_ALIAS")
                keyPassword = signingProp("AMMUSIC_KEY_PASSWORD")
            }
        }
    }

    // 本地单测跑在 JVM 上：android.jar 里的桩方法默认抛异常，改成返回默认值（null/0），
    // 这样带 Uri 等类型字段的解析函数也能在单测里跑通
    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    buildTypes {
        release {
            // 正式发包：R8 混淆 + 去掉无用代码 + 去掉无用资源
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            // 2026-11-14 起：Gradle 不再自动签（signingConfig 已摘掉，产物是 -unsigned.apk），
            // 统一用 `C:\toolchain\sign_release.ps1` 以外部提供的 cert/key 签名。
            // 原因见 `AMMusic-回滚恢复说明.md` 第二十三节：签名身份由用户指定，不跟构建绑死。
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        // 云更新要拿 VERSION_CODE / VERSION_NAME 跟远端比对
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.media3.exoplayer)
    // 影视播放：部分线路是 HLS（.m3u8），需要独立模块支持
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.common)
    implementation(libs.androidx.media3.datasource)
    implementation(libs.androidx.media3.database)

    implementation(libs.coil.compose)
    implementation(libs.reorderable)
    implementation(project(":lyrics"))


    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
    // 本地单测需要真的 org.json（android.jar 里的只是会抛异常的桩）：用来验证识曲等接口解析
    testImplementation("org.json:json:20240303")
}



























