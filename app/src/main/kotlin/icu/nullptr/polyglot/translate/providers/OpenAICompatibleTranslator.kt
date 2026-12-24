package icu.nullptr.polyglot.translate.providers

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.translate.TranslationRequest
import icu.nullptr.polyglot.translate.TranslationResult
import icu.nullptr.polyglot.translate.Translator
import java.net.HttpURLConnection
import java.net.URL

object OpenAICompatibleTranslator : Translator {
    const val DEFAULT_ENDPOINT = "https://api.openai.com/v1/chat/completions"
    const val DEFAULT_MODEL = "gpt-4o-mini"
    val THINK_BLOCK = Regex("^\\s*<think>[\\s\\S]*?</think>\\s*")

    override fun translate(request: TranslationRequest): TranslationResult =
        TranslationResult(
            texts = request.texts.map { text ->
                if (text.isBlank()) text else translateOne(text, request)
            },
        )

    fun chatCompletion(
        systemPrompt: String,
        userPrompt: String,
        timeoutMs: Int = 20_000,
        temperature: Double = 0.3,
    ): String {
        val apiKey = PolyglotRuntime.config.openAiApiKey
        require(apiKey.isNotBlank()) { "OpenAI-compatible API key is not configured" }
        return executeChatRequest(
            apiKey = apiKey,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            timeoutMs = timeoutMs,
            temperature = temperature,
        )
    }

    private fun translateOne(text: String, request: TranslationRequest): String {
        val apiKey = PolyglotRuntime.config.openAiApiKey
        require(apiKey.isNotBlank()) { "OpenAI-compatible API key is not configured" }

        val systemPrompt = PolyglotRuntime.config.openAiSystemPrompt
        val userPrompt = PolyglotRuntime.config.openAiUserPrompt
            .replace("{{to}}", request.targetLanguage)
            .replace("{{origin}}", text)

        return executeChatRequest(
            apiKey = apiKey,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            timeoutMs = request.timeoutMs,
            temperature = 0.2,
        )
    }

    private fun executeChatRequest(
        apiKey: String,
        systemPrompt: String,
        userPrompt: String,
        timeoutMs: Int,
        temperature: Double,
    ): String {
        val connection = URL(PolyglotRuntime.config.openAiEndpoint.ifBlank { DEFAULT_ENDPOINT })
            .openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.connectTimeout = timeoutMs
        connection.readTimeout = timeoutMs
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Authorization", "Bearer $apiKey")

        val body = buildChatBody(systemPrompt, userPrompt, temperature)
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

        return connection.use {
            val response = it.readBodyOrThrow()
            parseTranslation(response)
        }
    }

    private fun buildChatBody(systemPrompt: String, userPrompt: String, temperature: Double): String {
        val messages = JsonArray().apply {
            add(
                JsonObject().apply {
                    addProperty("role", "system")
                    addProperty("content", systemPrompt)
                },
            )
            add(
                JsonObject().apply {
                    addProperty("role", "user")
                    addProperty("content", userPrompt)
                },
            )
        }

        return JsonObject().apply {
            addProperty("model", PolyglotRuntime.config.openAiModel.ifBlank { DEFAULT_MODEL })
            addProperty("temperature", temperature)
            add("messages", messages)
        }.toString()
    }

    private fun parseTranslation(body: String): String {
        val choices = JsonParser.parseString(body)
            .asJsonObject["choices"]
            ?.takeIf { it.isJsonArray }
            ?.asJsonArray
            ?: throw IllegalStateException("OpenAI-compatible response missing choices")
        if (choices.size() == 0) {
            throw IllegalStateException("OpenAI-compatible response returned empty choices")
        }
        val content = choices[0]
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
            ?.get("message")
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
            ?.get("content")
            ?.takeIf { !it.isJsonNull && it.isJsonPrimitive }
            ?.asString
            ?: throw IllegalStateException("OpenAI-compatible response returned empty message content")
        return content.replace(THINK_BLOCK, "").trim()
    }

    private fun HttpURLConnection.readBodyOrThrow(): String {
        if (responseCode in 200..299) {
            return inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        }

        val errorBody = errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        throw IllegalStateException("OpenAI-compatible translate failed: HTTP $responseCode $responseMessage $errorBody")
    }

    private inline fun <T> HttpURLConnection.use(block: (HttpURLConnection) -> T): T =
        try {
            block(this)
        } finally {
            disconnect()
        }
}
