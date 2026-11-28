# Keep ZXing QR reader/writer entry points; R8 shrinks the rest.
-keep class com.google.zxing.qrcode.** { *; }
-keep class com.google.zxing.common.** { *; }
-keep class com.google.zxing.BinaryBitmap { *; }
-keep class com.google.zxing.MultiFormatReader { *; }
-keep class com.google.zxing.LuminanceSource { *; }
