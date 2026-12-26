// 移植自 AM-plus-plus 的独立歌词渲染引擎（io.github.zennmn.lyrickt，Apache-2.0，见同目录 LICENSE）。
// 只保留歌词渲染所需的源代码，不依赖宿主框架。
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "io.github.zennmn.lyrickt"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    // NativeLyricsView 继承自 RecyclerView，宿主代码需要能访问这个父类
    api(libs.androidx.recyclerview)
    implementation(libs.budoux)
}