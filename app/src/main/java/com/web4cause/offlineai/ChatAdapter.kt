package com.web4cause.offlineai

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.web4cause.offlineai.databinding.ItemMessageBinding

class ChatAdapter(
    private val messages: MutableList<ChatMessage>
) : RecyclerView.Adapter<ChatAdapter.MessageViewHolder>() {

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
        val tv = holder.binding.messageText

        tv.text = msg.text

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
        tv.background = bg

        val lp = tv.layoutParams as FrameLayout.LayoutParams
        lp.gravity = if (msg.isUser) Gravity.END else Gravity.START
        tv.layoutParams = lp
    }

    override fun getItemCount(): Int = messages.size

    fun addMessage(message: ChatMessage) {
        messages.add(message)
        notifyItemInserted(messages.lastIndex)
    }

    fun clear() {
        val size = messages.size
        if (size == 0) return
        messages.clear()
        notifyItemRangeRemoved(0, size)
    }
}
