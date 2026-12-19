# AVIK Render Compose consumer ProGuard/R8 rules
# Zero reflection, serialization, or JNI is used in avik-render-compose.
# No blanket -keep rules so consumer apps can shrink unused engine classes.
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}
