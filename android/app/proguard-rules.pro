# Tesseract's native part looks these up by name.
-keep class com.googlecode.tesseract.android.TessBaseAPI {
    long mNativeData;
    void onProgressValues(...);
}
-keepclasseswithmembers class com.googlecode.** { native <methods>; }
