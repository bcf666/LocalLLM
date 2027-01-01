package com.local.llm.server

import com.local.llm.di.ServiceLocator
import com.local.llm.engine.ChatMessage
import com.local.llm.engine.GenerationEvent
import com.local.llm.engine.RuntimeParams
import com.local.llm.engine.SamplingParams
import com.local.llm.engine.ThinkingLevel
import com.local.llm.util.Formatter
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Outcome of one handled request, used for logging. */
data class ApiResult(val status: Int, val tokens: Int = 0, val preview: String = "")

class ApiException(
    val status: Int,
    message: String,
    val type: String = "invalid_request_error",
    val code: String? = null
) : Exception(message)

/**
 * OpenAI-compatible REST layer on top of [com.local.llm.engine.LlamaEngine].
 *
 * Supported endpoints:
 *  - GET  /                 服务说明
 *  - GET  /health           健康检查
 *  - GET  /v1/models        模型列表（OpenAI models 格式）
 *  - POST /v1/chat/completions  对话补全（支持 stream / stream_options.include_usage）
 *  - POST /v1/completions       文本补全（支持 stream）
 *
 * Request defaults (sampling / thinking) follow the app's live settings; any
 * OpenAI-style field present in the request body overrides them.
 */
class OpenAiApi {

    fun handle(req: HttpRequest, res: ResponseWriter): ApiResult {
        val path = req.path.trimEnd('/').ifEmpty { "/" }
        return when {
            req.method == "OPTIONS" -> {
                res.respondCors()
                ApiResult(204)
            }
            req.method == "GET" && (path == "/" || path == "/v1") -> root(res)
            req.method == "GET" && path == "/health" -> health(res)
            req.method == "GET" && path == "/v1/models" -> models(res)
            req.method == "GET" && path.startsWith("/v1/models/") ->
                modelDetail(path.removePrefix("/v1/models/"), res)
            req.method == "POST" && path == "/v1/chat/completions" -> chatCompletions(req, res)
            req.method == "POST" && path == "/v1/completions" -> completions(req, res)
            req.method == "POST" && (path == "/v1/embeddings" || path == "/v1/images/generations" ||
                path == "/v1/audio/transcriptions" || path == "/v1/responses") ->
                throw ApiException(501, "当前版本未实现该接口：$path", "invalid_request_error", "unsupported_endpoint")
            else -> throw ApiException(404, "未知接口：${req.method} ${req.path}", "invalid_request_error", "not_found")
        }
    }

    // ------------------------------------------------------------------
    // Metadata endpoints
    // ------------------------------------------------------------------

    private fun root(res: ResponseWriter): ApiResult {
        val body = JSONObject().apply {
            put("name", "LocalLLM Local API")
            put("api", "openai-compatible")
            put("version", "1.0")
            put("endpoints", JSONArray().apply {
                put("GET /health")
                put("GET /v1/models")
                put("POST /v1/chat/completions")
                put("POST /v1/completions")
            })
        }
        res.respondJson(200, body.toString())
        return ApiResult(200)
    }

    private fun health(res: ResponseWriter): ApiResult {
        val engine = ServiceLocator.engine()
        val loaded = engine.isLoaded
        val body = JSONObject().apply {
            put("status", "ok")
            put("model_loaded", loaded)
            put("model", modelId())
            put("context_length", if (loaded) engine.getInfo().nCtx else 0)
        }
        res.respondJson(200, body.toString())
        return ApiResult(200)
    }

    private fun models(res: ResponseWriter): ApiResult {
        val engine = ServiceLocator.engine()
        val loaded = engine.isLoaded
        val entry = JSONObject().apply {
            put("id", modelId())
            put("object", "model")
            put("created", 0L)
            put("owned_by", "localllm")
            put("meta", JSONObject().apply {
                put("loaded", loaded)
                put("context_length", if (loaded) engine.getInfo().nCtx else 0)
            })
        }
        val body = JSONObject().apply {
            put("object", "list")
            put("data", JSONArray().put(entry))
        }
        res.respondJson(200, body.toString())
        return ApiResult(200)
    }

    private fun modelDetail(id: String, res: ResponseWriter): ApiResult {
        val current = modelId()
        if (id.isNotBlank() && id != current && id != "local-llm") {
            throw ApiException(404, "模型不存在：$id", "invalid_request_error", "model_not_found")
        }
        val engine = ServiceLocator.engine()
        val entry = JSONObject().apply {
            put("id", current)
            put("object", "model")
            put("created", 0L)
            put("owned_by", "localllm")
        }
        res.respondJson(200, entry.toString())
        return ApiResult(200)
    }

    // ------------------------------------------------------------------
    // /v1/chat/completions
    // ------------------------------------------------------------------

    private fun chatCompletions(req: HttpRequest, res: ResponseWriter): ApiResult {
        val body = parseBody(req)
        val messagesArr = body.optJSONArray("messages")
            ?: throw ApiException(400, "缺少 messages 字段")
        val messages = parseMessages(messagesArr)
        if (messages.isEmpty()) throw ApiException(400, "messages 不能为空")
        ensureModelLoaded()

        val stream = body.optBoolean("stream", false)
        val includeUsage = body.optJSONObject("stream_options")?.optBoolean("include_usage", false) ?: false
        val sampling = buildSampling(body)
        val thinking = resolveThinking(body)
        val prompt = applyThinking(messages, thinking)
        val model = modelId()
        val id = "chatcmpl-" + UUID.randomUUID().toString().replace("-", "").take(24)
        val created = System.currentTimeMillis() / 1000
        val promptTokens = estimatePromptTokens(prompt)

        if (!stream) {
            val result = generate(prompt, sampling) { }
            val json = JSONObject().apply {
                put("id", id)
                put("object", "chat.completion")
                put("created", created)
                put("model", model)
                put("choices", JSONArray().put(JSONObject().apply {
                    put("index", 0)
                    put("message", JSONObject().apply {
                        put("role", "assistant")
                        put("content", result.text)
                    })
                    put("finish_reason", result.finishReason)
                }))
                put("usage", usageJson(promptTokens, result.tokens))
            }
            res.respondJson(200, json.toString())
            return ApiResult(200, result.tokens, result.text.take(80))
        }

        res.startStream(200, "text/event-stream; charset=utf-8")
        var sentRole = false
        val result = try {
            generate(prompt, sampling) { piece ->
                if (!sentRole) {
                    sentRole = true
                    res.writeChunk(sseData(chatChunk(id, created, model, JSONObject().put("role", "assistant"), null)))
                }
                res.writeChunk(sseData(chatChunk(id, created, model, JSONObject().put("content", piece), null)))
            }
        } catch (e: ApiException) {
            // Headers are already sent; close the SSE stream cleanly with whatever the error was.
            res.writeChunk(sseData(errorJson(e.message ?: "生成失败", e.type, e.code)))
            res.writeChunk(sseData(chatChunk(id, created, model, JSONObject(), "stop")))
            res.writeChunk("data: [DONE]\n\n")
            throw e
        }
        if (!sentRole) {
            res.writeChunk(sseData(chatChunk(id, created, model, JSONObject().put("role", "assistant"), null)))
        }
        res.writeChunk(sseData(chatChunk(id, created, model, JSONObject(), result.finishReason)))
        if (includeUsage) {
            val usageChunk = JSONObject().apply {
                put("id", id)
                put("object", "chat.completion.chunk")
                put("created", created)
                put("model", model)
                put("choices", JSONArray())
                put("usage", usageJson(promptTokens, result.tokens))
            }
            res.writeChunk(sseData(usageChunk.toString()))
        }
        res.writeChunk("data: [DONE]\n\n")
        return ApiResult(200, result.tokens, result.text.take(80))
    }

    // ------------------------------------------------------------------
    // /v1/completions
    // ------------------------------------------------------------------

    private fun completions(req: HttpRequest, res: ResponseWriter): ApiResult {
        val body = parseBody(req)
        val promptText = when (val raw = body.opt("prompt")) {
            is String -> raw
            is JSONArray -> (0 until raw.length())
                .mapNotNull { i -> raw.optString(i).takeIf { it.isNotEmpty() } }
                .joinToString("\n")
            else -> throw ApiException(400, "缺少 prompt 字段")
        }
        if (promptText.isBlank()) throw ApiException(400, "prompt 不能为空")
        ensureModelLoaded()

        val stream = body.optBoolean("stream", false)
        val sampling = buildSampling(body)
        val thinking = resolveThinking(body)
        val prompt = applyThinking(listOf(ChatMessage("user", promptText)), thinking)
        val model = modelId()
        val id = "cmpl-" + UUID.randomUUID().toString().replace("-", "").take(24)
        val created = System.currentTimeMillis() / 1000
        val promptTokens = estimatePromptTokens(prompt)

        if (!stream) {
            val result = generate(prompt, sampling) { }
            val json = JSONObject().apply {
                put("id", id)
                put("object", "text_completion")
                put("created", created)
                put("model", model)
                put("choices", JSONArray().put(JSONObject().apply {
                    put("text", result.text)
                    put("index", 0)
                    put("logprobs", JSONObject.NULL)
                    put("finish_reason", result.finishReason)
                }))
                put("usage", usageJson(promptTokens, result.tokens))
            }
            res.respondJson(200, json.toString())
            return ApiResult(200, result.tokens, result.text.take(80))
        }

        res.startStream(200, "text/event-stream; charset=utf-8")
        val result = try {
            generate(prompt, sampling) { piece ->
                val chunk = JSONObject().apply {
                    put("id", id)
                    put("object", "text_completion")
                    put("created", created)
                    put("model", model)
                    put("choices", JSONArray().put(JSONObject().apply {
                        put("text", piece)
                        put("index", 0)
                        put("logprobs", JSONObject.NULL)
                        put("finish_reason", JSONObject.NULL)
                    }))
                }
                res.writeChunk(sseData(chunk.toString()))
            }
        } catch (e: ApiException) {
            res.writeChunk(sseData(errorJson(e.message ?: "生成失败", e.type, e.code)))
            res.writeChunk("data: [DONE]\n\n")
            throw e
        }
        val finalChunk = JSONObject().apply {
            put("id", id)
            put("object", "text_completion")
            put("created", created)
            put("model", model)
            put("choices", JSONArray().put(JSONObject().apply {
                put("text", "")
                put("index", 0)
                put("logprobs", JSONObject.NULL)
                put("finish_reason", result.finishReason)
            }))
        }
        res.writeChunk(sseData(finalChunk.toString()))
        res.writeChunk("data: [DONE]\n\n")
        return ApiResult(200, result.tokens, result.text.take(80))
    }

    // ------------------------------------------------------------------
    // Generation bridge
    // ------------------------------------------------------------------

    private data class GenResult(val text: String, val tokens: Int, val finishReason: String)

    private fun generate(
        prompt: List<ChatMessage>,
        params: SamplingParams,
        onText: (String) -> Unit
    ): GenResult {
        val filter = StopFilter(params.stop)
        val full = StringBuilder()
        var tokens = 0
        var finish = "stop"
        var error: String? = null
        runBlocking {
            ServiceLocator.engine().generate(prompt, params).collect { ev ->
                when (ev) {
                    is GenerationEvent.Token -> {
                        tokens++
                        val piece = filter.append(ev.text)
                        if (piece.isNotEmpty()) {
                            full.append(piece)
                            onText(piece)
                        }
                    }
                    is GenerationEvent.Done -> finish = mapFinish(ev.reason)
                    is GenerationEvent.Error -> error = ev.message
                }
            }
        }
        val err = error
        if (err != null) {
            throw ApiException(500, "生成失败：$err", "server_error", "generation_failed")
        }
        val rest = filter.flush()
        if (rest.isNotEmpty()) {
            full.append(rest)
            onText(rest)
        }
        return GenResult(full.toString(), tokens, finish)
    }

    private fun mapFinish(reason: String): String = when (reason) {
        "done" -> "length"
        "error" -> "stop"
        else -> "stop"
    }

    /**
     * Holds back up to `maxStopLength - 1` characters so a stop sequence split
     * across tokens is never leaked to the client.
     */
    private class StopFilter(private val stops: List<String>) {
        private val maxLen = stops.maxOfOrNull { it.length } ?: 0
        private val buf = StringBuilder()
        private var finished = false

        fun append(text: String): String {
            if (finished) return ""
            if (stops.isEmpty()) return text
            buf.append(text)
            for (s in stops) {
                if (s.isEmpty()) continue
                val idx = buf.indexOf(s)
                if (idx >= 0) {
                    val out = buf.substring(0, idx)
                    buf.setLength(0)
                    finished = true
                    return out
                }
            }
            val hold = maxLen - 1
            if (hold <= 0) {
                val out = buf.toString()
                buf.setLength(0)
                return out
            }
            if (buf.length > hold) {
                val take = buf.length - hold
                val out = buf.substring(0, take)
                buf.delete(0, take)
                return out
            }
            return ""
        }

        fun flush(): String {
            if (finished) return ""
            val out = buf.toString()
            buf.setLength(0)
            return out
        }
    }

    // ------------------------------------------------------------------
    // Request parsing / helpers
    // ------------------------------------------------------------------

    private fun parseBody(req: HttpRequest): JSONObject {
        val text = req.bodyString().trim()
        if (text.isEmpty()) throw ApiException(400, "请求体不能为空")
        return try {
            JSONObject(text)
        } catch (e: Exception) {
            throw ApiException(400, "请求体不是合法的 JSON：${e.message}")
        }
    }

    private fun ensureModelLoaded() {
        if (!ServiceLocator.engine().isLoaded) {
            throw ApiException(
                503,
                "模型未加载，请先在 LocalLLM 应用中加载 GGUF 模型",
                "service_unavailable",
                "model_not_loaded"
            )
        }
    }

    private fun modelId(): String {
        val path = ServiceLocator.engine().currentPath ?: return "local-llm"
        val name = File(path).name
        val base = if (name.endsWith(".gguf", ignoreCase = true)) name.dropLast(5) else name
        return base.ifBlank { "local-llm" }
    }

    private fun parseMessages(arr: JSONArray): List<ChatMessage> {
        val out = mutableListOf<ChatMessage>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val rawRole = o.optString("role", "user").ifBlank { "user" }
            val role = when (rawRole) {
                "system", "user", "assistant" -> rawRole
                else -> "user"
            }
            val content = contentText(o.opt("content"))
            if (content.isBlank() && role != "assistant") continue
            out.add(ChatMessage(role, content))
        }
        return out
    }

    private fun contentText(v: Any?): String = when (v) {
        is String -> v
        is JSONArray -> buildString {
            for (i in 0 until v.length()) {
                val part = v.optJSONObject(i) ?: continue
                val type = part.optString("type", "")
                if (type == "text" || type == "input_text" || type.isEmpty()) {
                    val t = part.optString("text", "")
                    if (t.isNotEmpty()) append(t)
                }
            }
        }
        else -> ""
    }

    private fun buildSampling(body: JSONObject): SamplingParams {
        var p = RuntimeParams.sampling.value
        if (body.has("temperature")) {
            p = p.copy(temp = body.optDouble("temperature", p.temp.toDouble()).toFloat().coerceIn(0f, 2f))
        }
        if (body.has("top_p")) {
            p = p.copy(topP = body.optDouble("top_p", p.topP.toDouble()).toFloat().coerceIn(0f, 1f))
        }
        if (body.has("top_k")) {
            p = p.copy(topK = body.optInt("top_k", p.topK).coerceIn(0, 200))
        }
        if (body.has("min_p")) {
            p = p.copy(minP = body.optDouble("min_p", p.minP.toDouble()).toFloat().coerceIn(0f, 1f))
        }
        val maxTokens = when {
            body.has("max_completion_tokens") -> body.optInt("max_completion_tokens", p.nPredict)
            body.has("max_tokens") -> body.optInt("max_tokens", p.nPredict)
            else -> p.nPredict
        }
        p = p.copy(nPredict = maxTokens.coerceIn(1, 8192))
        if (body.has("repeat_penalty")) {
            p = p.copy(repeatPenalty = body.optDouble("repeat_penalty", p.repeatPenalty.toDouble()).toFloat().coerceIn(1f, 2f))
        }
        if (body.has("presence_penalty")) {
            p = p.copy(presencePenalty = body.optDouble("presence_penalty", p.presencePenalty.toDouble()).toFloat().coerceIn(-2f, 2f))
        }
        if (body.has("frequency_penalty")) {
            p = p.copy(frequencyPenalty = body.optDouble("frequency_penalty", p.frequencyPenalty.toDouble()).toFloat().coerceIn(-2f, 2f))
        }
        if (body.has("seed")) {
            p = p.copy(seed = body.optLong("seed", p.seed))
        }
        val stopList = parseStop(body.opt("stop"))
        if (stopList.isNotEmpty()) p = p.copy(stop = stopList)
        return p
    }

    private fun parseStop(v: Any?): List<String> = when (v) {
        is String -> if (v.isNotEmpty()) listOf(v) else emptyList()
        is JSONArray -> (0 until v.length()).mapNotNull { i ->
            v.optString(i).takeIf { it.isNotEmpty() }
        }
        else -> emptyList()
    }

    private fun resolveThinking(body: JSONObject): ThinkingLevel {
        val raw = body.optString("reasoning_effort", "")
            .ifBlank { body.optString("thinking_level", "") }
            .ifBlank { body.optString("thinking", "") }
        if (raw.isBlank()) return RuntimeParams.thinking.value
        return when (raw.trim().lowercase()) {
            "off", "none", "disabled", "false" -> ThinkingLevel.OFF
            "low", "minimal" -> ThinkingLevel.LOW
            "medium", "default", "true" -> ThinkingLevel.MEDIUM
            "high", "xhigh", "max" -> ThinkingLevel.HIGH
            else -> RuntimeParams.thinking.value
        }
    }

    private fun applyThinking(messages: List<ChatMessage>, thinking: ThinkingLevel): List<ChatMessage> {
        val directive = "【思考强度：${thinking.label}】${thinking.directive}"
        val out = messages.toMutableList()
        val firstSystem = out.indexOfFirst { it.role == "system" }
        if (firstSystem >= 0) {
            val m = out[firstSystem]
            out[firstSystem] = m.copy(
                content = if (m.content.isBlank()) directive else m.content.trimEnd() + "\n\n" + directive
            )
        } else {
            out.add(0, ChatMessage("system", directive))
        }
        return out
    }

    private fun estimatePromptTokens(messages: List<ChatMessage>): Int =
        messages.sumOf { Formatter.estimateTokens(it.content) + 4 }.coerceAtLeast(1)

    private fun usageJson(promptTokens: Int, completionTokens: Int): JSONObject = JSONObject().apply {
        put("prompt_tokens", promptTokens)
        put("completion_tokens", completionTokens)
        put("total_tokens", promptTokens + completionTokens)
    }

    private fun sseData(json: String): String = "data: $json\n\n"

    private fun chatChunk(
        id: String,
        created: Long,
        model: String,
        delta: JSONObject,
        finishReason: String?
    ): String = JSONObject().apply {
        put("id", id)
        put("object", "chat.completion.chunk")
        put("created", created)
        put("model", model)
        put("choices", JSONArray().put(JSONObject().apply {
            put("index", 0)
            put("delta", delta)
            put("finish_reason", finishReason ?: JSONObject.NULL)
        }))
    }.toString()

    private fun errorJson(message: String, type: String, code: String?): String =
        JSONObject().apply {
            put("error", JSONObject().apply {
                put("message", message)
                put("type", type)
                if (code != null) put("code", code)
            })
        }.toString()
}
