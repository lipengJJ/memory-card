# Worker class names are persisted in the existing WorkManager database across app updates.
-keep class com.example.memorycalendar.** extends androidx.work.ListenableWorker { public <init>(...); }
# ONNX exposes JNI classes; the AAR also supplies its own native binding rules.
-keep class ai.onnxruntime.** { *; }
