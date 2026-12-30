# The app does not use Google Sign-In. Keep these compatibility classes shrinkable
# even if an upstream Play Services consumer rule asks R8 to retain them.
-keep,allowshrinking,allowoptimization class com.google.android.gms.auth.api.signin.** { *; }

# Fail the release build if any legacy Sign-In class definition survives shrinking.
-checkdiscard class com.google.android.gms.auth.api.signin.**
