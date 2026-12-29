package com.web4cause.offlineai

import java.util.UUID

data class ChatMessage(
    val text: String,
    val isUser: Boolean,
    val imagePath: String? = null,
    val id: String = UUID.randomUUID().toString(),
    val pinned: Boolean = false,
    val statsLine: String = "",
    val toolName: String = "",
    val toolDetail: String = ""
)
