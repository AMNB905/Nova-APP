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
        versionCode = 239
        versionName = "0.8.26"

        // Tinker 基线标识：补丁只能打在同一个 TINKER_ID 的 APK 上。
        // 每个正式版本一个值，同一版本的热修复包共用它（补丁版本靠 APK 的 MD5 区分）。
        manifestPlaceholders["TINKER_ID"] = versionCode.toString()

        // Tinker 壳 Application 用类名字符串加载代理类，D8 看不到这条引用；
        // 代理必须钉进主 dex，否则补丁加载器启动时找不到它。
        multiDexKeepProguard = file("multidex-keep.pro")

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
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.common)
    implementation(libs.androidx.media3.datasource)
    implementation(libs.androidx.media3.database)

    implementation(libs.coil.compose)
    implementation(libs.reorderable)
    implementation(libs.tinker.android.lib)


    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
}



















