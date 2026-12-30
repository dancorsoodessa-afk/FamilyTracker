# Legacy Google Sign-In is not used by FamilyTracker.
# Keep only shrinkable during optimization so R8 can remove any unused compatibility classes.
-keep,allowshrinking class com.google.android.gms.auth.api.signin.** { *; }
# Fail the Release build if any Google Sign-In class survives R8.
-checkdiscard class com.google.android.gms.auth.api.signin.**

# Temporary R8 diagnostics. Remove after the keep-rule source is corrected.
-printconfiguration build/outputs/mapping/configuration.txt
-whyareyoukeeping class com.google.android.gms.auth.api.signin.GoogleSignInAccount
-whyareyoukeeping class com.google.android.gms.auth.api.signin.internal.Storage
-whyareyoukeeping class com.google.android.gms.auth.api.signin.zab
-whyareyoukeeping class com.google.android.gms.common.api.GoogleApiActivity
-whyareyoukeeping class org.maplibre.android.geometry.LatLngBounds
