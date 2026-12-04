# Keep WebView @JavascriptInterface bridge methods for PokeScaleAndroid
-keepattributes JavascriptInterface
-keepclassmembers class app.pokescale.scanner.MainActivity$PokeScaleJsBridge {
    @android.webkit.JavascriptInterface <methods>;
}

# Keep Google ML Kit bundled Latin OCR classes
-keep class com.google.mlkit.** { *; }
