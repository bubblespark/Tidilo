# Proguard rules for Tidilo

# Jsoup HTML Parser
-dontwarn org.jsoup.**

# Readability4J Content Extractor & SLF4J Logging
-dontwarn net.dankito.readability4j.**
-dontwarn org.slf4j.**

# ML Kit GenAI (AICore)
-dontwarn com.google.mlkit.genai.**
# Structured Output deserializes @Generable classes by reflection.
-keep @com.google.mlkit.genai.schema.annotations.Generable class * { *; }

# ML Kit discovers this registrar through manifest metadata and reflection.
# Retain its constructor so SharedPrefManager is registered before client creation.
-keep class com.google.mlkit.common.internal.CommonComponentRegistrar {
    public <init>();
}

# ONNX Runtime: its native code finds these classes by name, and the library has no rule for them.
-keep class ai.onnxruntime.* { *; }
