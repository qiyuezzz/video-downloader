# AndroidX Test 引用的静态分析注解，运行测试时不需要。
-dontwarn com.google.errorprone.annotations.CanIgnoreReturnValue
-dontwarn com.google.errorprone.annotations.MustBeClosed

# 测试运行器从被测 APK 加载 Tracing 和 Kotlin 标准库。
-keep class androidx.tracing.Trace {
    public static *;
}
-keep class kotlin.** { *; }
