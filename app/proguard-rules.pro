# Play Services Base contains Parcelable compatibility classes used by its shared runtime.
# FamilyTracker does not integrate Google Sign-In; dependency checks enforce that no
# standalone Google Sign-In, Drive, or Games SDK is added.

# Temporary R8 diagnostic: identify the keep rule retaining the legacy compatibility class.
-whyareyoukeeping class com.google.android.gms.auth.api.signin.GoogleSignInAccount
