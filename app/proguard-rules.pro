# ProGuard rules for Zarf Mail

# Keep shrinking/obfuscation, but disable optimizer pass to avoid
# release-only Retrofit suspend signature rewrite regressions.
-dontoptimize

# JavaMail
-keep class com.sun.mail.** { *; }
-keep class javax.mail.** { *; }
-keep class javax.activation.** { *; }
-dontwarn com.sun.mail.**
-dontwarn javax.mail.**
-dontwarn javax.activation.**

# Room
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**

# ErrorProne Annotations (Tink/Security-Crypto)
-dontwarn com.google.errorprone.annotations.**

# Retrofit + Kotlin suspend (release)
# Retrofit reflectively inspects suspend function generic Continuation signatures.
# If minification rewrites these as raw Class, runtime crashes with:
# "Class cannot be cast to ParameterizedType".
-keepattributes Signature, InnerClasses, EnclosingMethod, RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations, AnnotationDefault, MethodParameters

# Keep API interfaces exactly (no shrinking/optimization/obfuscation).
-keep interface com.zarf.mail.data.remote.api.** {
    *;
}

# Keep Retrofit-annotated methods for any interface.
-keepclassmembers interface * {
    @retrofit2.http.* <methods>;
}

# Keep kotlin.Metadata used by Kotlin reflection/tooling.
-keep class kotlin.Metadata { *; }

# Gson model mapping (release):
# These DTOs rely mostly on field names for JSON mapping; obfuscation can break
# parsing and produce runtime null/type errors only in minified builds.
-keep class com.zarf.mail.data.remote.model.** { *; }
