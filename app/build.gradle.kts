import com.android.build.api.variant.HasUnitTestBuilder

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.celue.ai"
    compileSdk = 37
    compileSdkMinor = 2
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.celue.ai"
        minSdk = 31
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    val releaseStorePath = System.getenv("CELUE_RELEASE_STORE_FILE")
    signingConfigs {
        if (!releaseStorePath.isNullOrBlank() && file(releaseStorePath).exists()) {
            create("release") {
                storeFile = file(releaseStorePath)
                storePassword = System.getenv("CELUE_RELEASE_STORE_PASSWORD").orEmpty()
                keyAlias = System.getenv("CELUE_RELEASE_KEY_ALIAS").orEmpty()
                keyPassword = System.getenv("CELUE_RELEASE_KEY_PASSWORD").orEmpty()
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // 优先使用环境变量指定的正式签名；本地自用未配置时回退 debug 签名。
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            // 生产包绝不能开测试入口：DebugHooks / DebugSeed 都靠它 fail closed。
            buildConfigField("boolean", "TEST_HOOKS", "false")
        }
        // 测试包用单独的包名，和用户装的 release 互不影响（测试不碰用户的会话、Key、预测）
        debug {
            applicationIdSuffix = ".debug"
            buildConfigField("boolean", "TEST_HOOKS", "true")
        }
        // 和 release 一样（不可调试），但保留测试入口，用来真机量性能
        create("benchmark") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            applicationIdSuffix = ".benchmark"
            buildConfigField("boolean", "TEST_HOOKS", "true")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += setOf(
                "META-INF/AL2.0", "META-INF/LGPL2.1", "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/*.kotlin_module",
                "META-INF/versions/9/previous-compilation-data.bin"
            )
        }
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        // 迁移测试用手机库副本：gradle ... -Pcelue.v1db=<路径>
        unitTests.all { t -> (project.findProperty("celue.v1db") as String?)?.let { t.systemProperty("celue.v1db", it) } }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// Compose Preview (AGP 9.5) needs a unit-test component for every variant
// (debug/release/benchmark) to package resources/themes into the resource APK.
androidComponents {
    beforeVariants(selector().all()) { variant ->
        (variant as HasUnitTestBuilder).enableUnitTest = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.profileinstaller:profileinstaller:1.4.0")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")

    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    // Claude SDK（官方 Java SDK，Kotlin 直接用）
    implementation("com.anthropic:anthropic-java:3.8.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.xerial:sqlite-jdbc:3.47.2.0")
    testImplementation("org.robolectric:robolectric:4.18")
    testImplementation("androidx.test:core:1.7.0")

    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
}
