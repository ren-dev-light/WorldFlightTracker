# Keep Kotlin Serialization models, WebView JS bridge & AndroidX Window classes
-keepattributes *Annotation*, InnerClasses, JavascriptInterface
-dontnote kotlinx.serialization.AnnotationsKt

# Preserve LiveATC embedded player @JavascriptInterface bridge methods under R8 minification
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.ren.worldflighttracker.ui.components.LiveAtcWebController$JsBridge { *; }
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.ren.worldflighttracker.**$$serializer { *; }
-keepclassmembers class com.ren.worldflighttracker.** {
    *** Companion;
}
-keepclasseswithmembers class com.ren.worldflighttracker.** {
    kotlinx.serialization.KSerializer serializer(...);
}
