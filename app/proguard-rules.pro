# JNI entry points are resolved by class and method name.
-keep class dev.cartridge.engine.NativeEngine {
    *;
}

-keep class dev.cartridge.engine.VulkanDeviceInfo {
    <init>(boolean, java.lang.String, java.lang.String);
    boolean available;
    java.lang.String name;
    java.lang.String memory;
}

-keep interface dev.cartridge.engine.NativeEngine$TokenCallback {
    boolean onToken(java.lang.String);
}

-keep interface dev.cartridge.engine.NativeEngine$MediaCallback {
    void onEncodingImage();
    boolean onToken(java.lang.String);
}

# ChatViewModel passes anonymous implementations. C++ looks these names up.
-keepclassmembers class * implements dev.cartridge.engine.NativeEngine$TokenCallback {
    public boolean onToken(java.lang.String);
}

-keepclassmembers class * implements dev.cartridge.engine.NativeEngine$MediaCallback {
    public void onEncodingImage();
    public boolean onToken(java.lang.String);
}

-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Room entities, DAOs, the database, and the KSP implementation.
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao class * { *; }
-keep class * extends androidx.room.RoomDatabase { *; }
-keep class * extends androidx.room.migration.Migration { *; }
-keep class dev.cartridge.data.CartridgeDatabase_Impl { *; }

# Cartridge manifest, custom names, search results, and stored source links.
# Parsing uses kotlinx.serialization JsonObject keys, and these models carry the values.
-keep class dev.cartridge.cartridge.SamplingSpec { *; }
-keep class dev.cartridge.cartridge.CartridgeManifest { *; }
-keep class dev.cartridge.cartridge.InstalledCartridge { *; }
-keep class dev.cartridge.cartridge.CartridgeFormatException { *; }
-keep class dev.cartridge.search.SearchProvider { *; }
-keep class dev.cartridge.search.SearchConfig { *; }
-keep class dev.cartridge.search.SearchHit { *; }
-keep class dev.cartridge.search.SearchDigest { *; }
-keep class dev.cartridge.search.SearchOutcome { *; }
-keep class dev.cartridge.search.SourceLink { *; }

# Capability catalog values are kept across R8 even when only the hub reads them.
-keep class dev.cartridge.data.catalog.Artifact { *; }
-keep class dev.cartridge.data.catalog.Capability { *; }
-keep class dev.cartridge.data.catalog.DownloadMirror { *; }
-keep class dev.cartridge.data.catalog.DependencyPlan { *; }
-keep enum dev.cartridge.data.catalog.MirrorSource { *; }
-keep enum dev.cartridge.data.catalog.ArtifactType { *; }
-keep enum dev.cartridge.data.catalog.ArtifactAvailability { *; }
-keep enum dev.cartridge.data.catalog.MirrorPreference { *; }
-keep enum dev.cartridge.data.catalog.CapabilityInstallStatus { *; }
-keep enum dev.cartridge.data.catalog.SwitchMode { *; }
-keep class dev.cartridge.data.modality.DetectedModelProfile { *; }
-keep enum dev.cartridge.data.modality.ModelModality { *; }
-keep enum dev.cartridge.ui.adaptive.ChatShell { *; }
-keep enum dev.cartridge.data.voice.VoiceSessionState { *; }

# The remote repository parser reads JsonObject keys and constructs its models directly.
# Download progress travels through typed flows. AGP keeps the manifest-declared ModelDownloadService.

# Coroutines and serialization ship their own consumer rules.
# Keep the Android dispatcher lookup and the JSON runtime entry points R8 cannot see statically.
-keep class kotlinx.coroutines.android.AndroidDispatcherFactory { *; }
-keep class kotlinx.coroutines.android.AndroidExceptionPreHandler { *; }
-keep class kotlinx.serialization.json.Json { *; }
-keep class kotlinx.serialization.json.JsonObject { *; }
-keep class kotlinx.serialization.json.JsonArray { *; }
-keep class kotlinx.serialization.json.JsonPrimitive { *; }
