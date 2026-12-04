# Keep @JavascriptInterface bridge classes and methods intact under R8
-keepclassmembers class cn.pylin.xykcb.** {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes *Annotation*
-keepclassmembers class cn.pylin.xykcb.RustWebViewClient {
    *** interceptedState;
}
