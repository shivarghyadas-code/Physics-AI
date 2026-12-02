# The web page calls these methods by name, so they must not be renamed or removed.
-keepattributes JavascriptInterface
-keepclassmembers class com.shivarghya.physics.MainActivity$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
