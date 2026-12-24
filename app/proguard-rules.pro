-dontwarn io.github.libxposed.annotation.**
-adaptresourcefilecontents META-INF/xposed/java_init.list
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*
-keep,allowoptimization,allowobfuscation public class * extends io.github.libxposed.api.XposedModule {
    public <init>();
}
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken
-keep class icu.nullptr.polyglot.vocab.VocabEntry {
    *;
}
-keep class icu.nullptr.polyglot.vocab.VocabTestEngine$TestHistoryItem {
    *;
}
-keep class icu.nullptr.polyglot.vocab.WordStatsRepository$* {
    *;
}
-keep class icu.nullptr.polyglot.vocab.TvShowPackCatalogManager$* {
    *;
}
-assumenosideeffects class icu.nullptr.polyglot.util.LoggerKt {
    public static void logV(...);
    public static void logD(...);
}
