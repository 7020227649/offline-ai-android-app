package com.web4cause.offlineai

import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.recyclerview.widget.RecyclerView
import com.web4cause.offlineai.databinding.ItemMessageBinding

class ChatAdapter(
    private val messages: MutableList<ChatMessage>,
    private val onRunHtml: (CodeBlock) -> Unit = {},
    private val onCopyCode: (CodeBlock) -> Unit = {},
    private val onSaveCode: (CodeBlock) -> Unit = {},
    private val onMessageLongClick: (ChatMessage, Int) -> Unit = { _, _ -> }
) : RecyclerView.Adapter<ChatAdapter.MessageViewHolder>() {

    companion object {
        internal const val PAYLOAD_TEXT = "text"
    }

    private val collapsedThinkingIds = mutableSetOf<String>()
    private val expandedToolIds = mutableSetOf<String>()

    class MessageViewHolder(val binding: ItemMessageBinding) :
        RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MessageViewHolder {
        val binding = ItemMessageBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return MessageViewHolder(binding)
    }

    override fun onBindViewHolder(holder: MessageViewHolder, position: Int) {
        val msg = messages[position]
        val bubble = holder.binding.messageBubble
        val iv = holder.binding.messageImage

        if (!msg.imagePath.isNullOrBlank()) {
            val thumb = ImageAttachmentHelper.decodeThumbnail(msg.imagePath, maxDim = 512)
            if (thumb != null) {
                iv.setImageBitmap(thumb)
                iv.visibility = View.VISIBLE
            } else {
                iv.visibility = View.GONE
            }
        } else {
            iv.setImageDrawable(null)
            iv.visibility = View.GONE
        }

        bindThinkingAndText(holder, msg)

        bubble.setBackgroundResource(
            if (msg.isUser) R.drawable.bg_bubble_user else R.drawable.bg_bubble_ai
        )

        val lp = bubble.layoutParams as FrameLayout.LayoutParams
        lp.gravity = if (msg.isUser) Gravity.END else Gravity.START
        bubble.layoutParams = lp

        holder.binding.toolStepCard.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                val target = messages[pos]
                if (!expandedToolIds.add(target.id)) {
                    expandedToolIds.remove(target.id)
                }
                bindThinkingAndText(holder, target)
            }
        }

        holder.binding.thinkingCard.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                val target = messages[pos]
                if (!collapsedThinkingIds.add(target.id)) {
                    collapsedThinkingIds.remove(target.id)
                }
                bindThinkingAndText(holder, target)
            }
        }

        bubble.setOnLongClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                onMessageLongClick(messages[pos], pos)
            }
            true
        }
    }

    fun bindThinkingAndText(holder: MessageViewHolder, msg: ChatMessage) {
        val tv = holder.binding.messageText
        val iv = holder.binding.messageImage
        val card = holder.binding.thinkingCard
        val header = holder.binding.thinkingHeader
        val body = holder.binding.thinkingBody

        val toolCard = holder.binding.toolStepCard
        val toolHeader = holder.binding.toolStepHeader
        val toolBody = holder.binding.toolStepBody
        val statsView = holder.binding.statsText

        if (msg.isUser) {
            toolCard.visibility = View.GONE
            card.visibility = View.GONE
            holder.binding.codeActionsBar.visibility = View.GONE
            statsView.visibility = View.GONE
            tv.setTextColor(android.graphics.Color.WHITE)
            tv.text = if (msg.pinned) "⭐ ${msg.text}" else msg.text
            tv.visibility = if (msg.text.isEmpty() && iv.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            return
        }

        tv.setTextColor(androidx.core.content.ContextCompat.getColor(tv.context, R.color.text_primary))

        if (msg.toolName.isNotEmpty()) {
            val isExpanded = msg.id in expandedToolIds
            toolCard.visibility = View.VISIBLE
            toolHeader.text = if (isExpanded) {
                "🔧 Tool: ${msg.toolName} ✓  (tap to hide)"
            } else {
                "🔧 Tool: ${msg.toolName} ✓  (tap to show)"
            }
            toolBody.text = msg.toolDetail
            toolBody.visibility = if (isExpanded && msg.toolDetail.isNotBlank()) View.VISIBLE else View.GONE
        } else {
            toolCard.visibility = View.GONE
        }

        val pinPrefix = if (msg.pinned) "⭐ " else ""
        val split = MarkdownHelper.splitThinking(msg.text)
        val displayBody = if (split.hasThinking) split.answer else msg.text
        if (split.hasThinking) {
            card.visibility = View.VISIBLE
            val isCollapsed = msg.id in collapsedThinkingIds
            header.text = when {
                split.isStillThinking && isCollapsed -> "💭 Thinking…  (tap to show)"
                split.isStillThinking -> "💭 Thinking…  (tap to hide)"
                isCollapsed -> "💭 Thought process  (tap to show)"
                else -> "💭 Thought process  (tap to hide)"
            }
            body.text = split.thinking
            body.visibility = if (isCollapsed) View.GONE else View.VISIBLE

            if (split.answer.isNotEmpty()) {
                tv.text = MarkdownHelper.renderMarkdown("$pinPrefix${split.answer}")
                tv.visibility = View.VISIBLE
            } else {
                tv.visibility = View.GONE
            }
        } else {
            card.visibility = View.GONE
            tv.text = MarkdownHelper.renderMarkdown("$pinPrefix${msg.text}")
            tv.visibility = if (msg.text.isEmpty() && iv.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        val codeBlocks = MarkdownHelper.extractTypedCodeBlocks(displayBody)
        val actionsBar = holder.binding.codeActionsBar
        if (codeBlocks.isNotEmpty()) {
            val primaryBlock = codeBlocks.first()
            val htmlBlock = codeBlocks.firstOrNull { CodeFileHelper.isHtmlPreviewable(it) }
            val ext = CodeFileHelper.extensionForLanguage(primaryBlock.language, primaryBlock.code)
            actionsBar.visibility = View.VISIBLE

            holder.binding.runHtmlButton.apply {
                if (htmlBlock != null) {
                    visibility = View.VISIBLE
                    setOnClickListener { onRunHtml(htmlBlock) }
                } else {
                    visibility = View.GONE
                }
            }
            holder.binding.copyCodeButton.setOnClickListener { onCopyCode(primaryBlock) }
            holder.binding.saveCodeButton.apply {
                text = "Save .$ext"
                setOnClickListener { onSaveCode(primaryBlock) }
            }
        } else {
            actionsBar.visibility = View.GONE
        }

        if (msg.statsLine.isNotEmpty()) {
            statsView.text = msg.statsLine
            statsView.visibility = View.VISIBLE
        } else {
            statsView.visibility = View.GONE
        }
    }

    override fun onBindViewHolder(
        holder: MessageViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.contains(PAYLOAD_TEXT)) {
            bindThinkingAndText(holder, messages[position])
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    override fun getItemCount(): Int = messages.size

    fun messageAt(index: Int): ChatMessage? = messages.getOrNull(index)

    fun addMessage(message: ChatMessage): Int {
        messages.add(message)
        val idx = messages.lastIndex
        notifyItemInserted(idx)
        return idx
    }

    fun updateMessageText(index: Int, text: String) {
        if (index !in messages.indices) return
        messages[index] = messages[index].copy(text = text)
        notifyItemChanged(index, PAYLOAD_TEXT)
    }

    fun updateMessageResult(
        index: Int,
        text: String,
        statsLine: String,
        toolName: String = "",
        toolDetail: String = ""
    ) {
        if (index !in messages.indices) return
        messages[index] = messages[index].copy(
            text = text,
            statsLine = statsLine,
            toolName = toolName,
            toolDetail = toolDetail
        )
        notifyItemChanged(index, PAYLOAD_TEXT)
    }

    fun truncateFrom(index: Int) {
        if (index !in messages.indices) return
        val removed = messages.subList(index, messages.size)
        removed.forEach {
            collapsedThinkingIds.remove(it.id)
            expandedToolIds.remove(it.id)
        }
        val count = removed.size
        removed.clear()
        notifyItemRangeRemoved(index, count)
    }

    fun updatePinned(index: Int, pinned: Boolean) {
        if (index !in messages.indices) return
        messages[index] = messages[index].copy(pinned = pinned)
        notifyItemChanged(index, PAYLOAD_TEXT)
    }

    fun replaceAll(newMessages: List<ChatMessage>) {
        messages.clear()
        collapsedThinkingIds.clear()
        expandedToolIds.clear()
        messages.addAll(newMessages)
        notifyDataSetChanged()
    }

    fun clear() {
        val size = messages.size
        if (size == 0) return
        messages.clear()
        collapsedThinkingIds.clear()
        expandedToolIds.clear()
        notifyItemRangeRemoved(0, size)
    }
}
