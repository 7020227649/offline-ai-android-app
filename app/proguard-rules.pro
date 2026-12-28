# Keep JNI bridge methods, streaming callback, and data models when R8 runs
-keep class com.web4cause.offlineai.LocalModelEngine { *; }
-keep class com.web4cause.offlineai.LocalModelEngine$TokenBridge { *; }
-keep class com.web4cause.offlineai.ChatMessage { *; }
-keep class com.web4cause.offlineai.MindNode { *; }
-keep class com.web4cause.offlineai.MindMapDocument { *; }
-keep class com.web4cause.offlineai.SlideData { *; }
-keep class com.web4cause.offlineai.RagDocMeta { *; }

# Keep ML Kit offline text recognition classes when shrinking is enabled
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**
