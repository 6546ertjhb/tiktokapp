# Keep WebView JS bridge methods intact if ProGuard is later enabled
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
