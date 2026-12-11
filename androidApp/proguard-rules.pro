# 禹迹 (Tracks of Yu) Android Release R8 / ProGuard 规则

# 保留行号与源文件信息，便于排查线上崩溃栈
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod

# kotlinx.serialization：保护数据模型、扩展包契约与 AI 协议的生成序列化器
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class app.yuji.atlas.model.**$$serializer { *; }
-keep,includedescriptorclasses class app.yuji.atlas.core.pack.**$$serializer { *; }
-keep,includedescriptorclasses class app.yuji.atlas.core.ai.**$$serializer { *; }
-keepclassmembers class app.yuji.atlas.model.** {
    *** Companion;
}
-keepclassmembers class app.yuji.atlas.core.pack.** {
    *** Companion;
}
-keepclassmembers class app.yuji.atlas.core.ai.** {
    *** Companion;
}
-keepclasseswithmembers class app.yuji.atlas.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# 可选 Hearth (Rust / UniFFI / JNA) 桥接边界
-dontwarn com.sun.jna.**
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.Structure { *; }
-keep class uniffi.** { *; }
-dontwarn uniffi.**

# 协程与媒体播放边界
-dontwarn kotlinx.coroutines.**
-dontwarn io.github.kdroidfilter.composemediaplayer.**
