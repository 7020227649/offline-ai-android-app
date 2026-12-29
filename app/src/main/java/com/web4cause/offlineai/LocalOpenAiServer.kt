package com.web4cause.offlineai

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Lightweight local OpenAI-compatible API server bound strictly to 127.0.0.1:8080.
 * Allows PicoClaw (in Termux or its own APK) and other local tools to use
 * Offline Ai's loaded GGUF model as their offline brain.
 */
object LocalOpenAiServer {
    const val HOST = "127.0.0.1"
    const val PORT = 8080
    val BASE_URL = "http://$HOST:$PORT/v1"

    private val running = AtomicBoolean(false)
    private val requestCount = AtomicInteger(0)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var workerPool = Executors.newCachedThreadPool()

    fun isRunning(): Boolean = running.get()

    fun totalRequests(): Int = requestCount.get()

    @Synchronized
    fun start(port: Int = PORT): Result<Unit> = runCatching {
        if (running.get()) return@runCatching
        val sock = ServerSocket(port, 16, InetAddress.getByName(HOST))
        serverSocket = sock
        running.set(true)
        if (workerPool.isShutdown || workerPool.isTerminated) {
            workerPool = Executors.newCachedThreadPool()
        }

        acceptThread = Thread({
            while (running.get()) {
                val client = runCatching { sock.accept() }.getOrNull() ?: break
                runCatching { workerPool.execute { handleClient(client) } }
            }
        }, "OfflineAi-OpenAI-Server").apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread = null
        workerPool.shutdownNow()
    }

    private fun handleClient(socket: Socket) {
        runCatching {
            socket.use { sock ->
                sock.soTimeout = 60_000
                val input = BufferedInputStream(sock.getInputStream())
                val output = sock.getOutputStream()

                val requestLine = readLineAscii(input) ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val path = parts[1].substringBefore('?')

                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readLineAscii(input) ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        headers[line.substring(0, colon).trim().lowercase()] =
                            line.substring(colon + 1).trim()
                    }
                }

                if (method == "OPTIONS") {
                    sendCorsPreflight(output)
                    return
                }

                val isChunked = headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true
                val bodyBytes = when {
                    isChunked -> readChunkedBytes(input, 2_000_000)
                    else -> {
                        val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 2_000_000) ?: 0
                        if (contentLength > 0) readExactBytes(input, contentLength) else ByteArray(0)
                    }
                }
                val bodyText = String(bodyBytes, Charsets.UTF_8)

            when {
                method == "GET" && (path == "/" || path == "/health") -> {
                    val model = EngineHolder.engine.currentModelName() ?: "none"
                    val json = JSONObject()
                        .put("status", "ok")
                        .put("service", "Offline Ai OpenAI Bridge")
                        .put("provider", "web4cause.com")
                        .put("model", model)
                        .put("model_loaded", EngineHolder.engine.isModelLoaded())
                        .put("requests", requestCount.get())
                    sendJson(output, 200, json.toString())
                }
                method == "GET" && (path == "/v1/models" || path == "/models") -> {
                    val active = EngineHolder.engine.currentModelName() ?: "offline-ai-local"
                    val item = JSONObject()
                        .put("id", active)
                        .put("object", "model")
                        .put("created", System.currentTimeMillis() / 1000L)
                        .put("owned_by", "offline-ai")
                    val resp = JSONObject()
                        .put("object", "list")
                        .put("data", JSONArray().put(item))
                    sendJson(output, 200, resp.toString())
                }
                method == "POST" && (path == "/v1/chat/completions" || path == "/chat/completions") -> {
                    requestCount.incrementAndGet()
                    handleChatCompletion(bodyText, output)
                }
                else -> {
                    val err = JSONObject().put(
                        "error",
                        JSONObject().put("message", "Not found: $method $path").put("type", "invalid_request_error")
                    )
                    sendJson(output, 404, err.toString())
                }
            }
        }
        }
    }

    private fun handleChatCompletion(bodyText: String, output: OutputStream) {
        val engine = EngineHolder.engine
        if (!engine.isModelLoaded()) {
            val err = JSONObject().put(
                "error",
                JSONObject()
                    .put("message", "No GGUF model is loaded in Offline Ai. Open Offline Ai and load a model first.")
                    .put("type", "server_error")
            )
            sendJson(output, 503, err.toString())
            return
        }

        val req = runCatching { JSONObject(bodyText) }.getOrNull()
        if (req == null) {
            val err = JSONObject().put(
                "error",
                JSONObject().put("message", "Invalid JSON body").put("type", "invalid_request_error")
            )
            sendJson(output, 400, err.toString())
            return
        }

        val msgArr = req.optJSONArray("messages") ?: JSONArray()
        val systemParts = mutableListOf<String>()
        val turns = mutableListOf<ChatMessage>()
        for (i in 0 until msgArr.length()) {
            val obj = msgArr.optJSONObject(i) ?: continue
            val role = obj.optString("role", "user").lowercase()
            val content = extractContentText(obj.opt("content")).trim()
            if (content.isEmpty()) continue
            when (role) {
                "system" -> systemParts.add(content)
                "assistant" -> turns.add(ChatMessage(text = content, isUser = false))
                else -> turns.add(ChatMessage(text = content, isUser = true))
            }
        }

        if (turns.isEmpty()) {
            val err = JSONObject().put(
                "error",
                JSONObject().put("message", "No user messages provided").put("type", "invalid_request_error")
            )
            sendJson(output, 400, err.toString())
            return
        }

        val temperature = req.optDouble("temperature", 0.7).toFloat().coerceIn(0.0f, 1.5f)
        val maxTokens = req.optInt("max_tokens", 256).coerceIn(32, 1024)
        val stream = req.optBoolean("stream", false)
        val modelId = engine.currentModelName() ?: "offline-ai-local"
        val completionId = "chatcmpl-${System.currentTimeMillis()}"
        val created = System.currentTimeMillis() / 1000L

        val config = GenerationConfig(
            temperature = temperature,
            maxTokens = maxTokens,
            systemPrompt = systemParts.joinToString("\n\n")
        )

        if (stream) {
            val headers = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: text/event-stream; charset=utf-8\r\n" +
                "Cache-Control: no-cache\r\n" +
                "Connection: close\r\n" +
                "Access-Control-Allow-Origin: *\r\n\r\n"
            val headerOk = runCatching {
                output.write(headers.toByteArray(Charsets.UTF_8))
                output.flush()
            }.isSuccess
            if (!headerOk) return

            val streamResult = engine.generateStream(turns.takeLast(8), config) { chunk ->
                val deltaObj = JSONObject().put("content", chunk)
                val choice = JSONObject().put("index", 0).put("delta", deltaObj).put("finish_reason", JSONObject.NULL)
                val payload = JSONObject()
                    .put("id", completionId)
                    .put("object", "chat.completion.chunk")
                    .put("created", created)
                    .put("model", modelId)
                    .put("choices", JSONArray().put(choice))
                runCatching {
                    output.write("data: $payload\n\n".toByteArray(Charsets.UTF_8))
                    output.flush()
                }
            }

            if (streamResult.isFailure) {
                val errPayload = JSONObject().put(
                    "error",
                    JSONObject()
                        .put("message", streamResult.exceptionOrNull()?.message ?: "Generation failed")
                        .put("type", "server_error")
                )
                runCatching {
                    output.write("data: $errPayload\n\n".toByteArray(Charsets.UTF_8))
                    output.flush()
                }
                return
            }

            val endChoice = JSONObject().put("index", 0).put("delta", JSONObject()).put("finish_reason", "stop")
            val endPayload = JSONObject()
                .put("id", completionId)
                .put("object", "chat.completion.chunk")
                .put("created", created)
                .put("model", modelId)
                .put("choices", JSONArray().put(endChoice))
            runCatching {
                output.write("data: $endPayload\n\n".toByteArray(Charsets.UTF_8))
                output.write("data: [DONE]\n\n".toByteArray(Charsets.UTF_8))
                output.flush()
            }
        } else {
            val sb = StringBuilder()
            val result = engine.generateStream(turns.takeLast(8), config) { chunk ->
                sb.append(chunk)
            }
            if (result.isFailure) {
                val err = JSONObject().put(
                    "error",
                    JSONObject().put("message", result.exceptionOrNull()?.message ?: "Generation failed").put("type", "server_error")
                )
                sendJson(output, 500, err.toString())
                return
            }
            val msgObj = JSONObject().put("role", "assistant").put("content", sb.toString().trim())
            val choice = JSONObject().put("index", 0).put("message", msgObj).put("finish_reason", "stop")
            val resp = JSONObject()
                .put("id", completionId)
                .put("object", "chat.completion")
                .put("created", created)
                .put("model", modelId)
                .put("choices", JSONArray().put(choice))
            sendJson(output, 200, resp.toString())
        }
    }

    private fun extractContentText(raw: Any?): String = when (raw) {
        is String -> raw
        is JSONArray -> buildString {
            for (i in 0 until raw.length()) {
                val part = raw.optJSONObject(i) ?: continue
                if (part.optString("type") == "text") {
                    append(part.optString("text"))
                }
            }
        }
        else -> ""
    }

    private fun readLineAscii(input: BufferedInputStream): String? {
        val baos = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) return if (baos.size() == 0) null else baos.toString("US-ASCII")
            if (b == '\n'.code) break
            if (b != '\r'.code) baos.write(b)
            if (baos.size() > 16_384) break
        }
        return baos.toString("US-ASCII")
    }

    private fun readExactBytes(input: BufferedInputStream, length: Int): ByteArray {
        val out = ByteArray(length)
        var readTotal = 0
        while (readTotal < length) {
            val r = input.read(out, readTotal, length - readTotal)
            if (r <= 0) break
            readTotal += r
        }
        return if (readTotal == length) out else out.copyOf(readTotal)
    }

    private fun readChunkedBytes(input: BufferedInputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        while (out.size() < maxBytes) {
            val sizeLine = readLineAscii(input)?.substringBefore(';')?.trim() ?: break
            val chunkSize = sizeLine.toIntOrNull(16) ?: break
            if (chunkSize <= 0) break
            val remaining = maxBytes - out.size()
            val toRead = minOf(chunkSize, remaining)
            val data = readExactBytes(input, toRead)
            out.write(data)
            if (chunkSize > remaining) break
            // Consume trailing CRLF after chunk payload
            readLineAscii(input)
        }
        return out.toByteArray()
    }

    private fun sendCorsPreflight(output: OutputStream) {
        val resp = "HTTP/1.1 204 No Content\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
            "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n" +
            "Access-Control-Allow-Headers: Content-Type, Authorization\r\n" +
            "Connection: close\r\n\r\n"
        output.write(resp.toByteArray(Charsets.UTF_8))
        output.flush()
    }

    private fun sendJson(output: OutputStream, statusCode: Int, jsonBody: String) {
        val statusText = when (statusCode) {
            200 -> "OK"
            400 -> "Bad Request"
            404 -> "Not Found"
            500 -> "Internal Server Error"
            503 -> "Service Unavailable"
            else -> "OK"
        }
        val bodyBytes = jsonBody.toByteArray(Charsets.UTF_8)
        val headers = "HTTP/1.1 $statusCode $statusText\r\n" +
            "Content-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: ${bodyBytes.size}\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
            "Connection: close\r\n\r\n"
        output.write(headers.toByteArray(Charsets.UTF_8))
        output.write(bodyBytes)
        output.flush()
    }

    fun picoClawConfigSnippet(): String {
        val model = EngineHolder.engine.currentModelName() ?: "offline-ai-local"
        return JSONObject()
            .put("provider", "openai")
            .put("api_base", BASE_URL)
            .put("api_key", "offline-ai")
            .put("model", model)
            .toString(2)
    }

    /** Ready-to-paste OpenCode / AntiGem provider snippet pointing at Offline Ai. */
    fun openCodeConfigSnippet(): String {
        val model = EngineHolder.engine.currentModelName() ?: "offline-ai-local"
        val modelObj = JSONObject().put("name", "Offline Ai ($model)")
        val models = JSONObject().put(model, modelObj)
        val options = JSONObject()
            .put("baseURL", BASE_URL)
            .put("apiKey", "offline-ai")
        val provider = JSONObject()
            .put("npm", "@ai-sdk/openai-compatible")
            .put("name", "Offline Ai (Local)")
            .put("options", options)
            .put("models", models)
        return JSONObject()
            .put("provider", JSONObject().put("offline-ai", provider))
            .toString(2)
    }
}
