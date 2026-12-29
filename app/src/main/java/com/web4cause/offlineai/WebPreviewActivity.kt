package com.web4cause.offlineai

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Sandboxed 100% offline WebView runner for previewing AI-generated
 * HTML / CSS / JavaScript code blocks safely inside Offline Ai.
 *
 * - Network loads are strictly blocked (blockNetworkLoads = true)
 * - File & content URI access are disabled
 * - External navigations are blocked
 * - Displays JS console errors in a compact footer bar for quick debugging
 */
class WebPreviewActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_HTML_CODE = "extra_html_code"
        const val EXTRA_TITLE = "extra_title"
    }

    private var webView: WebView? = null
    private lateinit var consoleText: TextView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val rawHtml = intent.getStringExtra(EXTRA_HTML_CODE).orEmpty()
        val title = intent.getStringExtra(EXTRA_TITLE)?.ifBlank { "Live Preview" } ?: "Live Preview"
        val fullHtml = CodeFileHelper.wrapHtmlIfNeeded(rawHtml)
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.surface_bg))
        }

        // Compact header bar
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_gradient_header)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        val titleView = TextView(this).apply {
            text = title
            setTextColor(getColor(R.color.text_primary))
            textSize = 15f
            paint.isFakeBoldText = true
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        fun headerBtn(label: String, bgRes: Int, onClick: () -> Unit): Button = Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 11.5f
            setTextColor(getColor(R.color.text_primary))
            setBackgroundResource(bgRes)
            minHeight = 0
            minimumHeight = 0
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(12), dp(6), dp(12), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
            setOnClickListener { onClick() }
        }

        val reloadBtn = headerBtn("Reload", R.drawable.bg_pill_chip) {
            consoleText.visibility = View.GONE
            webView?.loadDataWithBaseURL(null, fullHtml, "text/html", "UTF-8", null)
        }

        val saveBtn = headerBtn("Save .html", R.drawable.bg_send_button) {
            val block = CodeBlock("html", fullHtml)
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) { CodeFileHelper.saveToDownloads(applicationContext, block) }
                if (isFinishing || isDestroyed) return@launch
                res.onSuccess { path ->
                    Toast.makeText(this@WebPreviewActivity, "Saved $path", Toast.LENGTH_LONG).show()
                }.onFailure { err ->
                    Toast.makeText(this@WebPreviewActivity, "Save failed: ${err.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        val closeBtn = headerBtn("Close", R.drawable.bg_pill_chip) { finish() }

        header.addView(titleView)
        header.addView(reloadBtn)
        header.addView(saveBtn)
        header.addView(closeBtn)

        consoleText = TextView(this).apply {
            setBackgroundColor(0xFF1E293B.toInt())
            setTextColor(0xFFFCA5A5.toInt())
            textSize = 11f
            setPadding(dp(12), dp(6), dp(12), dp(6))
            visibility = View.GONE
        }

        val preview = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                @Suppress("DEPRECATION")
                allowFileAccessFromFileURLs = false
                @Suppress("DEPRECATION")
                allowUniversalAccessFromFileURLs = false
                blockNetworkLoads = true
                loadWithOverviewMode = true
                useWideViewPort = true
                builtInZoomControls = true
                displayZoomControls = false
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val scheme = request?.url?.scheme?.lowercase().orEmpty()
                    return scheme != "about" && scheme != "data"
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(msg: ConsoleMessage?): Boolean {
                    if (msg != null && msg.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                        consoleText.text = "JS Error (L${msg.lineNumber()}): ${msg.message()}"
                        consoleText.visibility = View.VISIBLE
                    }
                    return true
                }
            }
            loadDataWithBaseURL(null, fullHtml, "text/html", "UTF-8", null)
        }
        webView = preview

        root.addView(header)
        root.addView(preview)
        root.addView(consoleText)
        setContentView(root)
    }

    override fun onDestroy() {
        webView?.let { wv ->
            wv.stopLoading()
            wv.loadUrl("about:blank")
            wv.destroy()
        }
        webView = null
        super.onDestroy()
    }
}
