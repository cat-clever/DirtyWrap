# Shizuku API 通过反射调用 SDK 内部方法 Shizuku.newProcess(String[], String[], String)
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-keepclassmembers class rikka.shizuku.Shizuku {
    private static *** newProcess(...);
    public static *** *;
}
-dontwarn rikka.shizuku.**
-dontwarn moe.shizuku.**

# libdwksu.so 通过 JNI 符号名直接绑定 com.dirtywrap.app.core.KsuNative
-keep class com.dirtywrap.app.core.KsuNative {
    native <methods>;
}
