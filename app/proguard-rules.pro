# Legacy Google Sign-In is not used by FamilyTracker.
# Keep only shrinkable during optimization so R8 can remove any unused compatibility classes.
-keep,allowshrinking class com.google.android.gms.auth.api.signin.** { *; }
# Fail the Release build if any Google Sign-In class survives R8.
-checkdiscard class com.google.android.gms.auth.api.signin.**
