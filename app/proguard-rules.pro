# Keep JNI bridge methods, streaming callback, and data models when R8 runs
-keep class com.web4cause.offlineai.LocalModelEngine { *; }
-keep class com.web4cause.offlineai.LocalModelEngine$TokenBridge { *; }
-keep class com.web4cause.offlineai.ChatMessage { *; }
