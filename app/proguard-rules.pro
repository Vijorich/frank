# --- kotlinx-serialization (official rules, scoped to our app package) ---
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# App @Serializable classes: keep Companion + generated $$serializer.
-keep,includedescriptorclasses class app.frank.**$$serializer { *; }
-keepclassmembers class app.frank.** {
    *** Companion;
}
-keepclasseswithmembers class app.frank.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# --- Ktor (okhttp engine): artifacts ship consumer rules; only silence the
# optional deps we don't use.
-dontwarn org.slf4j.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# ktor IntellijIdeaDebugDetector references java.lang.management (JVM-only, guarded)
-dontwarn java.lang.management.**

# --- Room 3: the reified builders load `<Name>_Impl` reflectively.
-keep class * extends androidx.room3.RoomDatabase { <init>(); }

# --- Robolectric/timber: nothing needed (timber is reflection-free).

# Keep source-file/line-number metadata so release crash logs can be retraced
# offline with the release mapping (`mapping-vX.Y.Z.txt.gz`).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
