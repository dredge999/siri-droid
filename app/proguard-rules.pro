# VOSK uses JNA to bind the native Kaldi library.
-keep class org.vosk.** { *; }
-dontwarn org.vosk.**

# Keep JNA classes used by VOSK.
-keep class com.sun.jna.** { *; }
-dontwarn com.sun.jna.**

# Keep generic signatures for kotlinx.serialization.
-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*
-keepclassmembers class **$$serializer { *; }
-dontwarn kotlinx.serialization.**

# Drop android.util.Log from app and library bytecode in release builds.
# isLoggable is forced false so "if (Log.isLoggable) Log.d(...)" blocks fold away.
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
    public static int wtf(...);
    public static int println(int, java.lang.String, java.lang.String);
    public static java.lang.String getStackTraceString(java.lang.Throwable);
}

-assumevalues class android.util.Log {
    public static boolean isLoggable(java.lang.String, int) return false;
}

-assumenosideeffects class java.io.PrintStream {
    public void println(...);
    public void print(...);
    public void printf(...);
}

-assumenosideeffects class java.io.PrintWriter {
    public void println(...);
    public void print(...);
    public void printf(...);
}

-assumenosideeffects class java.lang.Throwable {
    public void printStackTrace();
    public void printStackTrace(java.io.PrintStream);
    public void printStackTrace(java.io.PrintWriter);
}

# SLF4J / Timber, if a dependency references them. No-op so release keeps no logger calls.
-assumenosideeffects class timber.log.Timber {
    public static void v(...);
    public static void d(...);
    public static void i(...);
    public static void w(...);
    public static void e(...);
    public static void wtf(...);
    public static void log(...);
    public static *** tag(...);
}

-assumenosideeffects class org.slf4j.Logger {
    public void trace(...);
    public void debug(...);
    public void info(...);
    public void warn(...);
    public void error(...);
    public boolean isTraceEnabled();
    public boolean isDebugEnabled();
    public boolean isInfoEnabled();
    public boolean isWarnEnabled();
    public boolean isErrorEnabled();
}

-dontwarn timber.log.**
-dontwarn org.slf4j.**
