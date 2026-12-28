# Keep JNI bridge methods and streaming callback when shrinking is enabled
-keep class com.web4cause.offlineai.LocalModelEngine { *; }
-keep class com.web4cause.offlineai.LocalModelEngine$TokenBridge { *; }
