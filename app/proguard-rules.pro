# Release builds keep no debug/info logging.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# The release APK leaves out the native library of androidx.graphics.path (app/build.gradle.kts). This class is
# the only way to the code that loads it. It must not stay in the APK: then the build stops here, and the library
# must come back.
-checkdiscard class androidx.graphics.path.PathIteratorApi34Impl
-keep,allowshrinking class androidx.graphics.path.PathIteratorApi34Impl { *; }
