import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val cartridgeLocalProperties = Properties().apply {
    val local = rootProject.file("local.properties")
    if (local.isFile) {
        local.inputStream().use(::load)
    }
}

fun cartridgeSecret(property: String, env: String): String? {
    System.getenv(env)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    return cartridgeLocalProperties.getProperty(property)?.trim()?.takeIf { it.isNotEmpty() }
}

val cartridgeKeystorePath = cartridgeSecret("cartridge.keystore.path", "CARTRIDGE_KEYSTORE_PATH")
val cartridgeKeystorePassword = cartridgeSecret("cartridge.keystore.password", "CARTRIDGE_KEYSTORE_PASSWORD")
val cartridgeKeyAlias = cartridgeSecret("cartridge.key.alias", "CARTRIDGE_KEY_ALIAS")
val cartridgeKeyPassword = cartridgeSecret("cartridge.key.password", "CARTRIDGE_KEY_PASSWORD")
val cartridgeKeystoreFile = cartridgeKeystorePath?.let { path ->
    val candidate = file(path)
    if (candidate.isAbsolute) candidate else rootProject.file(path)
}?.takeIf { it.isFile }
val cartridgeReleaseSigningReady = cartridgeKeystoreFile != null &&
    cartridgeKeystorePassword != null &&
    cartridgeKeyAlias != null &&
    cartridgeKeyPassword != null

android {
    namespace = "dev.cartridge"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.cartridge"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.3.0"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
                // Debug builds of ggml are unusably slow. The app can still be a debug APK.
                arguments += "-DCMAKE_BUILD_TYPE=Release"
            }
        }
    }

    signingConfigs {
        if (cartridgeReleaseSigningReady) {
            val store = cartridgeKeystoreFile!!
            val storePasswordValue = cartridgeKeystorePassword!!
            val alias = cartridgeKeyAlias!!
            val keyPasswordValue = cartridgeKeyPassword!!
            create("release") {
                storeFile = store
                storePassword = storePasswordValue
                keyAlias = alias
                keyPassword = keyPasswordValue
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (cartridgeReleaseSigningReady) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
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
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    packaging {
        jniLibs {
            // Extract libllama.so / libggml.so / libggml-cpu.so so the linker can resolve DT_NEEDED.
            useLegacyPackaging = true
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
