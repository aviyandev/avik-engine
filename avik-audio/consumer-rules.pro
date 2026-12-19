# AVIK Audio consumer ProGuard/R8 rules
# Zero reflection or JNI is used in avik-audio; SoundPool/AudioTrack/MediaPlayer
# callbacks are kept by Android platform default rules.
# No blanket -keep rules so consumer apps can shrink unused engine classes.
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}
