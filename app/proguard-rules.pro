# VOSK uses JNA to bind the native Kaldi library.
-keep class org.vosk.** { *; }
-dontwarn org.vosk.**

# Keep JNA classes used by VOSK.
-keep class com.sun.jna.** { *; }
-dontwarn com.sun.jna.**

# ML Kit Prompt API (Gemini Nano) is reflection-heavy.
-keep class com.google.mlkit.genai.** { *; }
-dontwarn com.google.mlkit.genai.**

# Keep generic signatures for kotlinx.serialization.
-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*
-keepclassmembers class **$$serializer { *; }
-dontwarn kotlinx.serialization.**