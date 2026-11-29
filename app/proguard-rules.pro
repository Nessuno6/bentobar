# kotlinx.serialization keeps its generated serializers via its own consumer rules.
# Keep the accessibility service (referenced from the manifest only). The tile services and the other manifest
# components are kept by the rules AGP generates from the manifest.
-keep class com.meridian11.books.bentobar.bar.BarService { *; }

# Run by name as root through app_process (items/RootTool): nothing in the app calls it.
-keep class com.meridian11.books.bentobar.items.RootTool { public static void main(java.lang.String[]); }

# Started in Shizuku's UserService process by reflection (items/ShizukuService).
-keep class com.meridian11.books.bentobar.items.ShizukuService { *; }

# Device batteries' link (items/Link): Google's Cross device SDK and Play services' parcelables, read by reflection.
-keep class com.google.ambient.crossdevice.** { *; }
-keep class com.google.android.gms.dtdi.** { *; }
-dontwarn com.google.ambient.crossdevice.**

# On-device Gemini Nano via ML Kit GenAI Prompt API and Android AICore (AIDL / reflection).
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_genai_prompt.** { *; }
-keep class com.google.android.gms.internal.mlkit_genai_common.** { *; }
-keep class com.google.android.apps.aicore.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.apps.aicore.**
