-keepattributes *Annotation*,InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.bitsaje.app.model.**$$serializer { *; }
-keepclassmembers class com.bitsaje.app.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.bitsaje.app.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
