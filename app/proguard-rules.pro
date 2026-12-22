-keepattributes *Annotation*
-keepclassmembers class * {
    @kotlinx.serialization.SerialName <fields>;
}
-keep class io.requery.android.database.** { *; }
-keepattributes Signature,InnerClasses,EnclosingMethod
-keep @kotlinx.serialization.Serializable class com.agelectronica.doctor4assistant.** { *; }
-keep class com.agelectronica.doctor4assistant.**$$serializer { *; }
-keep @dagger.hilt.android.AndroidEntryPoint class * { *; }
-keep @dagger.hilt.android.lifecycle.HiltViewModel class * { *; }
-keep class com.google.zxing.qrcode.** { *; }

-keep class com.agelectronica.doctor4assistant.BuildConfig { public static final java.lang.String NVIDIA_KEY; }
