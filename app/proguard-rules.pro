# ATV Remote — R8 keep rules (release minification is currently disabled in
# build.gradle.kts; these rules are ready for when it is switched on).
-keepattributes Signature,InnerClasses,EnclosingMethod

# Keep our own packages (reflection is not used heavily, but be safe).
-keep class com.atvremote.** { *; }

-dontwarn org.jetbrains.annotations.**
