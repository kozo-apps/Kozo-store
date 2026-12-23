# Kozo Store R8 / ProGuard Rules
# Keep kotlinx.serialization runtime and generated serializers for GitHub REST API and meta.json DTOs.

-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod, SourceFile, LineNumberTable
-dontnote kotlinx.serialization.AnnotationsKt

# Keep explicitly declared serializer methods on @Serializable models
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep all Kozo Store remote and local serialization models + their Companion / $$serializer classes
-keep,includedescriptorclasses class com.kozo.gitstore.data.remote.model.** { *; }
-keep,includedescriptorclasses class com.kozo.gitstore.data.local.model.** { *; }

-keepclassmembers class com.kozo.gitstore.data.remote.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.kozo.gitstore.data.remote.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class com.kozo.gitstore.data.local.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.kozo.gitstore.data.local.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Generic kotlinx.serialization keep rules for any @Serializable class in this app
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}
-if @kotlinx.serialization.Serializable class ** {
    static **$* *;
}
-keepclassmembers class <2>$<3> {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep Room database & entities
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-dontwarn androidx.room.paging.**

# Keep WorkManager CoroutineWorker subclasses instantiated by reflection
-keep class com.kozo.gitstore.worker.** { *; }
-keep class * extends androidx.work.CoroutineWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Keep PackageInstaller BroadcastReceiver and callback operation enum
-keep class com.kozo.gitstore.system.InstallStatusReceiver { *; }
-keep class * extends android.content.BroadcastReceiver {
    public <init>();
}
-keep enum com.kozo.gitstore.system.InstallerOperation { *; }

# Keep encrypted GitHub PAT storage and DataStore preference classes
-keep class com.kozo.gitstore.data.local.prefs.SecureTokenCipher { *; }
-keep class com.kozo.gitstore.data.local.prefs.AppPreferences { *; }
-keep class com.kozo.gitstore.data.local.prefs.AppPreferences$Keys { *; }
-keep class com.kozo.gitstore.data.local.prefs.UserSettings { *; }
-keepclassmembers class * extends androidx.datastore.preferences.protobuf.GeneratedMessageLite {
    <fields>;
}

# OkHttp optional platform warnings
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.bouncycastle.**
