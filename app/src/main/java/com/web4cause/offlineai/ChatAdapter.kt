package com.web4cause.offlineai

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.web4cause.offlineai.databinding.ItemMessageBinding

class ChatAdapter(
    private val messages: MutableList<ChatMessage>,
    private val onMessageLongClick: (ChatMessage, Int) -> Unit = { _, _ -> }
) : RecyclerView.Adapter<ChatAdapter.MessageViewHolder>() {

    companion object {
        private const val PAYLOAD_TEXT = "text"
    }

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
        val context = holder.itemView.context
        val bubble = holder.binding.messageBubble
        val tv = holder.binding.messageText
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

        tv.text = msg.text
        tv.visibility = if (msg.text.isEmpty() && iv.visibility == View.VISIBLE) View.GONE else View.VISIBLE

        val density = context.resources.displayMetrics.density
        val bg = GradientDrawable().apply {
            cornerRadius = 14f * density
            setColor(
                ContextCompat.getColor(
                    context,
                    if (msg.isUser) R.color.bubble_user else R.color.bubble_ai
                )
            )
        }
        bubble.background = bg

        val lp = bubble.layoutParams as FrameLayout.LayoutParams
        lp.gravity = if (msg.isUser) Gravity.END else Gravity.START
        bubble.layoutParams = lp

        bubble.setOnLongClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                onMessageLongClick(messages[pos], pos)
            }
            true
        }
    }

    override fun onBindViewHolder(
        holder: MessageViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.contains(PAYLOAD_TEXT)) {
            val msg = messages[position]
            holder.binding.messageText.text = msg.text
            holder.binding.messageText.visibility =
                if (msg.text.isEmpty() && holder.binding.messageImage.visibility == View.VISIBLE) {
                    View.GONE
                } else {
                    View.VISIBLE
                }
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

    fun clear() {
        val size = messages.size
        if (size == 0) return
        messages.clear()
        notifyItemRangeRemoved(0, size)
    }
}
