# AVIK Render GLES consumer ProGuard/R8 rules
# AvikGlesRenderer implements GLSurfaceView.Renderer (kept by Android platform rules)
# and uses direct GLES30 calls with zero reflection or JNI.
# No blanket -keep rules so consumer apps can shrink unused engine classes.
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}
