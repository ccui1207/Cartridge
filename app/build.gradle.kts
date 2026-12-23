import java.io.File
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

fun cartridgeFile(raw: String?): File? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return null
    val candidate = file(text)
    return if (candidate.isAbsolute) candidate else rootProject.file(text)
}

fun cartridgeNdkDir(): File? {
    cartridgeFile(cartridgeLocalProperties.getProperty("ndk.dir"))?.takeIf { it.isDirectory }?.let { return it }
    val sdk = cartridgeFile(cartridgeLocalProperties.getProperty("sdk.dir")) ?: return null
    return sdk.resolve("ndk").listFiles()?.filter { it.isDirectory }?.maxByOrNull { it.name }
}

fun cartridgeOnPath(name: String): File? {
    val path = System.getenv("PATH") ?: return null
    return path.split(File.pathSeparator).asSequence()
        .map { File(it, name) }
        .firstOrNull { it.isFile }
}

fun cartridgeFindNamed(dir: File, name: String, depth: Int): File? {
    if (!dir.isDirectory || depth < 0) return null
    val direct = dir.resolve(name)
    if (direct.isFile) return direct
    dir.listFiles()?.forEach { child ->
        if (child.isDirectory) {
            cartridgeFindNamed(child, name, depth - 1)?.let { return it }
        }
    }
    return null
}

fun cartridgeSpirvDir(sdk: File): File? {
    val named = listOf(
        "share/cmake/SPIRV-Headers",
        "lib/cmake/SPIRV-Headers",
        "Lib/cmake/SPIRV-Headers",
    ).map { sdk.resolve(it) }.firstOrNull { it.resolve("SPIRV-HeadersConfig.cmake").isFile }
    if (named != null) return named
    for (root in listOf(sdk.resolve("share"), sdk.resolve("lib"), sdk.resolve("Lib"))) {
        cartridgeFindNamed(root, "SPIRV-HeadersConfig.cmake", 4)?.let { return it.parentFile }
    }
    return null
}

fun cartridgeVulkanLoader(ndk: File): File? {
    val hosts = ndk.resolve("toolchains/llvm/prebuilt").listFiles()?.filter { it.isDirectory }.orEmpty()
    for (host in hosts) {
        val abi = host.resolve("sysroot/usr/lib/aarch64-linux-android")
        val direct = abi.resolve("libvulkan.so")
        if (direct.isFile) return direct
        val versioned = abi.listFiles()?.filter { it.isDirectory }
            ?.mapNotNull { dir -> dir.name.toIntOrNull()?.let { it to dir.resolve("libvulkan.so") } }
            ?.filter { it.first >= 26 && it.second.isFile }
            ?.maxByOrNull { it.first }
            ?.second
        if (versioned != null) return versioned
    }
    return null
}

fun cartridgeGlslc(sdk: File?, ndk: File?): File? {
    listOfNotNull(
        sdk?.resolve("Bin/glslc.exe"),
        sdk?.resolve("bin/glslc"),
        sdk?.resolve("Bin/glslc"),
    ).firstOrNull { it.isFile }?.let { return it }
    val tools = ndk?.resolve("shader-tools") ?: return null
    return tools.walkTopDown().maxDepth(3).firstOrNull { it.isFile && it.name.startsWith("glslc") }
}

fun cartridgeHostCompilers(ndk: File?): Pair<File, File>? {
    val gcc = cartridgeOnPath("gcc.exe") ?: cartridgeOnPath("gcc")
    val gxx = cartridgeOnPath("g++.exe") ?: cartridgeOnPath("g++")
    if (gcc != null && gxx != null) return gcc to gxx
    cartridgeOnPath("cl.exe")?.let { return it to it }
    val bin = ndk?.resolve("toolchains/llvm/prebuilt")?.listFiles()
        ?.firstOrNull { it.isDirectory }
        ?.resolve("bin")
        ?: return null
    val clang = listOf("clang.exe", "clang").map { bin.resolve(it) }.firstOrNull { it.isFile }
    val clangxx = listOf("clang++.exe", "clang++").map { bin.resolve(it) }.firstOrNull { it.isFile }
    if (clang != null && clangxx != null) return clang to clangxx
    return null
}

data class CartridgeVulkanLayout(
    val sdk: File?,
    val headers: File,
    val glslc: File,
    val loader: File,
    val spirvDir: File,
    val hostC: File,
    val hostCxx: File,
)

fun detectCartridgeVulkan(): Pair<CartridgeVulkanLayout?, String> {
    val ndk = cartridgeNdkDir()
    val sdk = System.getenv("VULKAN_SDK")?.trim()?.takeIf { it.isNotEmpty() }?.let { File(it) }
        ?: cartridgeFile(cartridgeLocalProperties.getProperty("vulkan.sdk.dir"))
    val headers = cartridgeFile(cartridgeLocalProperties.getProperty("vulkan.headers.dir"))
        ?: sdk?.resolve("Include")?.takeIf { it.isDirectory }
        ?: sdk?.resolve("include")
    val hpp = headers?.resolve("vulkan/vulkan.hpp")
    if (hpp == null || !hpp.isFile) {
        return null to "vulkan.hpp was not found (set VULKAN_SDK or vulkan.sdk.dir / vulkan.headers.dir)"
    }
    val glslc = cartridgeGlslc(sdk, ndk)
        ?: return null to "glslc was not found in the Vulkan SDK or the NDK shader-tools"
    val loader = ndk?.let(::cartridgeVulkanLoader)
        ?: return null to "NDK libvulkan.so was not found"
    val spirv = sdk?.let(::cartridgeSpirvDir)
        ?: return null to "SPIRV-HeadersConfig.cmake was not found under the Vulkan SDK"
    val host = cartridgeHostCompilers(ndk)
        ?: return null to "no host C++ compiler was found for vulkan-shaders-gen"
    return CartridgeVulkanLayout(sdk, headers, glslc, loader, spirv, host.first, host.second) to ""
}

fun cartridgeCmakePath(path: File): String = path.absolutePath.replace('\\', '/')

val cartridgeVulkanRequest = (project.findProperty("enableVulkan") as? String)?.trim()?.lowercase()
val (detectedVulkan, cartridgeVulkanReason) = detectCartridgeVulkan()
val cartridgeEnableVulkan = when (cartridgeVulkanRequest) {
    "false" -> false
    "true" -> {
        if (detectedVulkan == null) {
            throw GradleException(
                "enableVulkan=true but the Vulkan host tools are incomplete: $cartridgeVulkanReason. " +
                    "CPU builds omit -PenableVulkan or pass -PenableVulkan=false.",
            )
        }
        true
    }
    else -> detectedVulkan != null
}
val cartridgeVulkanOffReason = when {
    cartridgeEnableVulkan -> ""
    cartridgeVulkanRequest == "false" -> "enableVulkan=false"
    else -> cartridgeVulkanReason.ifBlank { "Vulkan SDK was not detected" }
}
if (cartridgeEnableVulkan) {
    logger.lifecycle("Cartridge Vulkan backend: ON")
} else {
    logger.lifecycle("Cartridge Vulkan backend: OFF ($cartridgeVulkanOffReason)")
}

android {
    namespace = "dev.cartridge"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.cartridge"
        minSdk = 26
        targetSdk = 35
        versionCode = 9
        versionName = "0.6.0"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
                // Debug builds of ggml are unusably slow. The app can still be a debug APK.
                arguments += "-DCMAKE_BUILD_TYPE=Release"
                arguments += "-DCARTRIDGE_ENABLE_VULKAN=${if (cartridgeEnableVulkan) "ON" else "OFF"}"
                val layout = detectedVulkan
                if (cartridgeEnableVulkan && layout != null) {
                    arguments += "-DCARTRIDGE_VULKAN_HEADERS=${cartridgeCmakePath(layout.headers)}"
                    arguments += "-DCARTRIDGE_GLSLC=${cartridgeCmakePath(layout.glslc)}"
                    arguments += "-DCARTRIDGE_VULKAN_LIBRARY=${cartridgeCmakePath(layout.loader)}"
                    arguments += "-DSPIRV-Headers_DIR=${cartridgeCmakePath(layout.spirvDir)}"
                    arguments += "-DCARTRIDGE_HOST_C=${cartridgeCmakePath(layout.hostC)}"
                    arguments += "-DCARTRIDGE_HOST_CXX=${cartridgeCmakePath(layout.hostCxx)}"
                    layout.sdk?.let { arguments += "-DCARTRIDGE_VULKAN_SDK=${cartridgeCmakePath(it)}" }
                }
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
            // Link against the NDK stub at build time. Only Android provides the runtime loader.
            excludes += "**/libvulkan.so"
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

// Robolectric fetches Android SDK jars outside Gradle. Use the same Maven
// Central endpoint as mavenCentral() for these downloads as well.
tasks.withType<Test>().configureEach {
    systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
}
