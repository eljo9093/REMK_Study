-keepattributes *Annotation*
-keepclassmembers class eu.remk.study.MainActivity$OtlAndroidBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
