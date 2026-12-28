package com.web4cause.offlineai

data class ChatMessage(
    val text: String,
    val isUser: Boolean,
    val imagePath: String? = null
)
