# Ponts appelés par le JavaScript des pages (WebView) : noms gardés.
-keepclassmembers class app.kumolys.cloud.** {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
