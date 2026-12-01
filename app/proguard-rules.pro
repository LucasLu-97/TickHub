# TickHub release rules.
# Shrink unused code/dex/resources to cut APK/AAB size and ART (odex/vdex)
# footprint. Obfuscation stays OFF: readable stack traces + safe reflection.
# 取舍：-dontobfuscate 牺牲了混淆带来的体积收益与逆向门槛，换取可读堆栈和
# 反射稳定性；R8 shrink 仍启用，靠下方精确 keep 规则兜住框架反射入口。
-dontobfuscate
# No global -dontwarn: targeted rules below cover the known noisy libraries.

# ---- kotlinx.serialization (generated serializers / companions) ----
# 1.0.5 曾把 data.** 整包 keep 收窄，结果首次扫描写入 JSON 后再反序列化时
# 触发序列化类缺失，表现为“扫描后闪退、之后一进仓库页就闪退”。体积收益
# 远小于正确性风险，恢复整包 keep。精确规则保留，便于将来有仪器化测试后再收窄。
-keepattributes *Annotation*, InnerClasses, Signature, Exceptions
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
# Generated serializers (incl. descriptor classes) and companion serializer
# factories for our own data models. No whole-package data keep: UI/domain/
# repository remain shrinkable.
-keep,includedescriptorclasses class com.luxxcas.tickhub.data.**$$serializer { *; }
-keepclassmembers class com.luxxcas.tickhub.data.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
# 必须保留所有数据模型成员：Kotlin serialization 在首次真正写入/读取 JSON
# 时才用到部分字段，shrink 在编译期看不出来。
-keep class com.luxxcas.tickhub.data.** { *; }

# Enums referenced by name from serialized state.
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# ---- DataStore / coroutines: keep framework-instantiated internals ----
# 同属 1.0.5 回归防线：DataStore 内部反射类不能靠 consumer rules 猜。
-keep class androidx.datastore.** { *; }
-dontwarn androidx.datastore.**
-dontwarn kotlinx.coroutines.**

# ---- WorkManager / Room: restore broad keeps for runtime safety ----
-keep class androidx.work.impl.** { *; }
-keep class androidx.room.** { *; }
# WorkManager 2.x pulls Room in transitively and reflectively constructs
# WorkDatabase_Impl (Room-generated). WorkManagerInitializer reflectively calls
# its no-arg constructor before Application.onCreate. Keep those exact classes,
# not the whole androidx.work.impl / androidx.room packages.
-keep class androidx.work.impl.WorkDatabase_Impl { *; }
-keep class androidx.work.WorkManagerInitializer { *; }
# App Startup reflectively instantiates initializers (Class.forName via manifest).
-keep class * extends androidx.startup.Initializer { *; }
# WorkManager reflectively constructs InputMerger / ListenableWorker by no-arg ctor.
-keep class * extends androidx.work.InputMerger { public <init>(); }
-keep class * extends androidx.work.ListenableWorker { *; }

# ---- Android components instantiated by framework by name ----
-keep class * extends android.app.BroadcastReceiver { *; }
-keep class com.luxxcas.tickhub.TickHubApp { *; }
-keep class com.luxxcas.tickhub.ui.MainActivity { *; }

# ---- Compose / networking ----
-keep class androidx.compose.ui.platform.ComposeView { *; }
-dontwarn androidx.compose.**
-dontwarn okhttp3.**
# security-crypto/Tink references compile-only errorprone annotations at runtime.
-dontwarn com.google.errorprone.**
-dontwarn com.google.crypto.tink.**
