# Preserve line numbers & source attributes for Play Console crash deobfuscation
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Keep WebView @JavascriptInterface bridge class & methods for PokeScaleAndroid
-keepattributes JavascriptInterface
-keep class app.pokescale.scanner.MainActivity$PokeScaleJsBridge {
    @android.webkit.JavascriptInterface <methods>;
}

# Keep Google ML Kit OCR classes (both bundled github and Play Services play flavors)
-keep class com.google.mlkit.** { *; }
