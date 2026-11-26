# Room and Compose ship their own consumer rules. Nothing extra needed.

# pdfbox-android: optional JPEG2000 / crypto paths we never use
-dontwarn com.gemalto.jp2.**
-dontwarn org.bouncycastle.**
-dontwarn javax.xml.**
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
