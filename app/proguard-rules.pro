-keep class com.local.llm.engine.LlamaEngine { *; }
-keep class com.local.llm.engine.TokenCallback { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
-keep class com.squareup.okhttp3.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
