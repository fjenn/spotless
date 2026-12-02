# JNA reaches these by reflection and by name from native code.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class app.spotless.core.ffi.** { *; }
-dontwarn java.awt.**
