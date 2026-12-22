# ---- 聚合音乐 R8 keep 规则 ----
# kotlinx.serialization：保留 @Serializable 类的 serializer 与 Companion
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod, Exceptions
-keepclassmembers class **.*$Companion { kotlinx.serialization.KSerializer serializer(...); }
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
    static **$* *;
    <fields>;
}
-keepclassmembers class ** {
    @kotlinx.serialization.SerialName <fields>;
}
-keep,includedescriptorclasses class com.wxmusic.app.core.**$$serializer { *; }
-keep class com.wxmusic.app.core.** { *; }

# OkHttp / Okio
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase

# Media3 / ExoPlayer（反射构建 Renderer / 解码器）
-keep class androidx.media3.** { *; }
-keep interface androidx.media3.** { *; }
-dontwarn androidx.media3.**

# Kotlin 协程 / 反射元数据
-dontwarn kotlinx.coroutines.**
-keep class kotlin.Metadata { *; }
-keepclassmembers class kotlin.coroutines.** { *; }

# Coil
-dontwarn coil.**

# 应用组件（Manifest 已 keep；这里确保 Service / Activity 不被裁）
-keep class com.wxmusic.app.MainActivity { *; }
-keep class com.wxmusic.app.player.PlaybackService { *; }
-keep class com.wxmusic.app.data.DownloadService { *; }

# v2.0.0：Haze 背景模糊（graphicsLayer / RenderEffect，按类名反射查找少量 API）
-keep class dev.chrisbanes.haze.** { *; }
-dontwarn dev.chrisbanes.haze.**
