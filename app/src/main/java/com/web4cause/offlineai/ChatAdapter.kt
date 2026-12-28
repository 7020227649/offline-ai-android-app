package com.web4cause.offlineai

import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.recyclerview.widget.RecyclerView
import com.web4cause.offlineai.databinding.ItemMessageBinding

class ChatAdapter(
    private val messages: MutableList<ChatMessage>,
    private val onMessageLongClick: (ChatMessage, Int) -> Unit = { _, _ -> }
) : RecyclerView.Adapter<ChatAdapter.MessageViewHolder>() {

    companion object {
        private const val PAYLOAD_TEXT = "text"
    }

    private var lastAnimatedPosition = -1
    private val enterInterpolator = DecelerateInterpolator(1.6f)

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
        val tv = holder.binding.messageText
        val iv = holder.binding.messageImage

        // Always reset visual state before any optional animation so recycled/updated bubbles never stay hidden.
        holder.itemView.animate().cancel()
        holder.itemView.alpha = 1f
        holder.itemView.translationX = 0f
        holder.itemView.translationY = 0f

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

        bubble.setBackgroundResource(
            if (msg.isUser) R.drawable.bg_bubble_user else R.drawable.bg_bubble_ai
        )

        val lp = bubble.layoutParams as FrameLayout.LayoutParams
        lp.gravity = if (msg.isUser) Gravity.END else Gravity.START
        bubble.layoutParams = lp

        bubble.setOnLongClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                bubble.animate()
                    .scaleX(0.96f)
                    .scaleY(0.96f)
                    .setDuration(90)
                    .withEndAction {
                        bubble.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                    }
                    .start()
                onMessageLongClick(messages[pos], pos)
            }
            true
        }

        // Subtle entrance slide for newly added bubbles while keeping text immediately readable.
        if (position > lastAnimatedPosition) {
            lastAnimatedPosition = position
            holder.itemView.alpha = 0.72f
            holder.itemView.translationY = 18f
            holder.itemView.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(180)
                .setInterpolator(enterInterpolator)
                .start()
        }
    }

    override fun onBindViewHolder(
        holder: MessageViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.contains(PAYLOAD_TEXT)) {
            // Guarantee streaming updates are always fully visible immediately.
            holder.itemView.animate().cancel()
            holder.itemView.alpha = 1f
            holder.itemView.translationX = 0f
            holder.itemView.translationY = 0f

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
        lastAnimatedPosition = -1
        notifyItemRangeRemoved(0, size)
    }
}
