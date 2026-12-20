# Kozo Store R8 / ProGuard Rules
# Keep kotlinx.serialization runtime and generated serializers for GitHub REST API and meta.json DTOs.

-keepattributes *Annotation*, InnerClasses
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
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# Keep WorkManager CoroutineWorker subclasses instantiated by reflection
-keep class com.kozo.gitstore.worker.** { *; }

# OkHttp optional platform warnings
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.bouncycastle.**
