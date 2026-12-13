# R8 rules for the release build. Library rules (Room, kotlinx.serialization, DataStore, Compose)
# come from their consumer rules; these cover what only this app's code needs.

# JNI: vnc_jni.c binds the native methods by their Java_..._VncClient_* names, and looks up the
# callbacks with GetMethodID. A failed lookup does not throw; the connection just fails, so keep them.
# Every callback the native code calls is a private method whose name starts with "on" (onResize,
# onFrame, onClipboard, onCursor), so a new one is kept without a change here.
-keep class com.itsmatin.marionette.android.vnc.VncClient {
    native <methods>;
    private *** on*(...);
}
-keep class com.itsmatin.marionette.android.vnc.VncClient$Companion {
    native <methods>;
}
# The native code returns failure codes as HandshakeFailure.Kind ordinals.
-keepclassmembers enum com.itsmatin.marionette.android.vnc.HandshakeFailure$Kind { *; }

# Room makes the generated database class by its name (AppDatabase_Impl).
-keep class * extends androidx.room.RoomDatabase { <init>(); }

# Navigation 3 saves the back stack with each key's serializer, looked up by class at restore time.
-keep class * implements androidx.navigation3.runtime.NavKey { *; }
-keepclassmembers class * implements androidx.navigation3.runtime.NavKey {
    static ** Companion;
}
-keepclassmembers class com.itsmatin.marionette.android.*Key$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}
