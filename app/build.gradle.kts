plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.kotlinAndroid)
    alias(libs.plugins.ksp)
    id("com.google.gms.google-services")
    id("dagger.hilt.android.plugin")
    id("com.google.firebase.crashlytics")
    id("kotlin-parcelize")
}

android {
    namespace = "com.example.rush_hz_plus"
    testNamespace = "com.example.rush_hz_plus.test"  // ← 테스트 전용 네임스페이스
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.rush_hz_plus"
        minSdk = 26  // Vosk, TFLite, NDK 지원을 위해 24 이상 필수
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Room 스키마 내보내기 위치 지정
    ksp {
        arg("room.schemaLocation", "$projectDir/schemas")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isDebuggable = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11  // ← 1.8 → 11
        targetCompatibility = JavaVersion.VERSION_11   // ← 1.8 → 11
    }

    kotlinOptions {
        jvmTarget = "11"  // ← 1.8 → 11 (Java 11과 일치)
    }

    // ViewBinding
    buildFeatures {
        buildConfig = true
        viewBinding = true
    }
}

configurations.all {
    resolutionStrategy {
        force("org.jetbrains.kotlin:kotlin-stdlib:1.9.24")
        force("org.jetbrains.kotlin:kotlin-stdlib-jdk7:1.9.24")
        force("org.jetbrains.kotlin:kotlin-stdlib-jdk8:1.9.24")
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.legacy.support.v4)
    implementation(libs.androidx.lifecycle.livedata.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.kotlinx.metadata.jvm)

    // Annotation
    implementation(libs.androidx.annotation)

    // Room
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // Navigation
    implementation(libs.androidx.navigation.fragment.ktx)

    // Lifecycle Process
    implementation(libs.androidx.lifecycle.process)

    // DataStore
    implementation(libs.androidx.datastore.core.android)
    implementation(libs.androidx.datastore.preferences)

    // Hilt (의존성 주입)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    // Hilt + WorkManager 통합
    implementation(libs.androidx.hilt.work)

    // Coroutines + Flow
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)

    // WorkManager (백그라운드 작업)
    implementation(libs.androidx.work.runtime.ktx)

    // Vosk (키워드 감지)
    implementation(libs.vosk.android)

    // TensorFlow Lite (TFLite 추론)
    implementation(libs.tensorflow.lite)
    implementation(libs.tensorflow.lite.support)

    // Firebase BOM + Services
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.analytics)
    implementation(libs.firebase.auth)
    implementation(libs.firebase.database)
    implementation(libs.firebase.firestore)
    implementation(libs.firebase.messaging)
    implementation(libs.kotlinx.coroutines.play.services)

    // Gson (JSON 직렬화)
    implementation(libs.gson)

    // Timber (로깅)
    implementation(libs.timber)

    // Crashlytics
    implementation(libs.firebase.crashlytics)

    // GPS
    implementation(libs.play.services.location)

    // 테스트 종속성
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)

    // MockK (모킹 라이브러리)
    testImplementation(libs.mockk)
    androidTestImplementation(libs.mockk.android)

    // 코루틴 테스트
    testImplementation(libs.kotlinx.coroutines.test)

    // Android 테스트
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)

    // Room 테스트
    androidTestImplementation(libs.androidx.room.testing)
}