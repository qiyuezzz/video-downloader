# YoutubeDL-Android rules
-keep class com.yausername.youtubedl_android.** { *; }

# Commons Compress 通过公开的无参构造函数反射注册 ZIP 扩展字段。
# 保留具体实现及构造函数，避免 yt-dlp 解压 Python 和 FFmpeg 时初始化失败。
-keep,allowobfuscation class org.apache.commons.compress.archivers.zip.** implements org.apache.commons.compress.archivers.zip.ZipExtraField {
    public <init>();
}

# WorkManager 通过反射创建 Room 生成的数据库实现，必须保留无参构造函数。
-keep class androidx.work.impl.WorkDatabase_Impl {
    <init>();
}

# 移除所有 Log 调用以减小体积并保护隐私
-assumenosideeffects class android.util.Log {
    public static *** d(...);
    public static *** v(...);
    public static *** i(...);
    public static *** w(...);
    public static *** e(...);
}

# 进一步压缩混淆
-repackageclasses ''
-allowaccessmodification
-optimizations !code/simplification/arithmetic,!field/*,!class/merging/*
-mergeinterfacesaggressively
