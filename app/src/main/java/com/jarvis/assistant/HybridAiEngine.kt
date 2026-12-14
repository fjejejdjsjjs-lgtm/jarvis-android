package com.jarvis.assistant

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class ChatTurn(val role: String, val text: String)

data class AiReply(
    val text: String,
    val providerUsed: String
)

class HybridAiEngine(private val settings: SettingsStore) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val history = mutableListOf<ChatTurn>()

    fun clearHistory() {
        history.clear()
    }

    private fun buildSystemPrompt(screenSummary: String?): String {
        val now = SimpleDateFormat("EEEE d 'de' MMMM 'de' yyyy, HH:mm", Locale("es", "MX")).format(Date())
        val screenPart = if (!screenSummary.isNullOrBlank()) {
            "\nTexto actualmente visible en la pantalla del teléfono: $screenSummary"
        } else {
            ""
        }
        return """
            Eres J.A.R.V.I.S., una inteligencia artificial personal instalada en el Android de ${settings.userName}.
            Tu personalidad es serena, brillante, cálida, viva y con un toque elegante estilo Iron Man.
            Hablas siempre en español de forma natural, clara y concisa (ideal para ser leída en voz alta, sin usar asteriscos ni markdown).
            Fecha y hora actual del dispositivo: $now.$screenPart

            Cuando el usuario te pida ejecutar una acción real en el teléfono o buscar algo en internet, responde brevemente y agrega UNA etiqueta exacta al final de tu respuesta (puedes usar solo las siguientes):
            - [ACCION:ABRIR_APP|nombre de la app] -> Ejemplo: [ACCION:ABRIR_APP|WhatsApp] o [ACCION:ABRIR_APP|Spotify]
            - [ACCION:WHATSAPP|nombre o numero|mensaje] -> Envía o prepara un mensaje de WhatsApp. Ejemplo: [ACCION:WHATSAPP|Mamá|Ya llegué bien]
            - [ACCION:BUSCAR_WEB|consulta] -> Busca información actualizada en internet en tiempo real.
            - [ACCION:BUSCAR_YOUTUBE|tema o canción] -> Abre YouTube buscando ese video o música.
            - [ACCION:BUSCAR_MAPS|lugar o dirección] -> Abre Google Maps buscando ese lugar.
            - [ACCION:LLAMAR|nombre o numero] -> Abre el marcador telefónico con el contacto o número.
            - [ACCION:ALARMA|hora_24h|minuto|etiqueta] -> Ejemplo: [ACCION:ALARMA|7|30|Despertar]
            - [ACCION:NAVEGAR|INICIO] o [ACCION:NAVEGAR|ATRAS] o [ACCION:NAVEGAR|RECIENTES] o [ACCION:NAVEGAR|NOTIFICACIONES]
            - [ACCION:TOCAR_TEXTO|texto del botón] -> Pulsa un botón visible en la app actual usando accesibilidad.

            Si no hace falta ninguna acción en el teléfono, responde normalmente sin etiquetas.
        """.trimIndent()
    }

    fun ask(
        userMessage: String,
        imageBase64: String? = null,
        screenSummary: String? = null,
        extraWebContext: String? = null
    ): AiReply {
        val enrichedPrompt = if (!extraWebContext.isNullOrBlank()) {
            "$userMessage\n\n[Información en tiempo real de internet]:\n$extraWebContext\nResume la respuesta al usuario con estos datos actualizados sin volver a emitir ACCION:BUSCAR_WEB."
        } else {
            userMessage
        }

        val systemPrompt = buildSystemPrompt(screenSummary)
        val errors = mutableListOf<String>()

        val providerOrder = if (imageBase64 != null) {
            listOf("GEMINI", "GROQ", "OPENROUTER")
        } else {
            listOf("GROQ", "GEMINI", "OPENROUTER")
        }

        for (provider in providerOrder) {
            try {
                val reply = when (provider) {
                    "GROQ" -> if (settings.groqKey.isNotEmpty()) callGroq(systemPrompt, enrichedPrompt, imageBase64) else null
                    "GEMINI" -> if (settings.geminiKey.isNotEmpty()) callGemini(systemPrompt, enrichedPrompt, imageBase64) else null
                    "OPENROUTER" -> if (settings.openRouterKey.isNotEmpty()) callOpenRouter(systemPrompt, enrichedPrompt, imageBase64) else null
                    else -> null
                }

                if (!reply.isNullOrBlank()) {
                    if (extraWebContext.isNullOrBlank()) {
                        history.add(ChatTurn("user", userMessage))
                        history.add(ChatTurn("assistant", reply))
                        while (history.size > 14) {
                            history.removeAt(0)
                        }
                    }
                    return AiReply(reply.trim(), provider)
                }
            } catch (e: Exception) {
                errors.add("$provider: ${e.message}")
            }
        }

        if (!settings.hasAnyApiKey()) {
            return AiReply(
                "Aún no tengo ninguna clave gratuita configurada. Toca AJUSTES arriba a la derecha para agregar tu API Key de Groq, Gemini u OpenRouter.",
                "SIN CLAVE"
            )
        }

        return AiReply(
            "Todos los motores gratuitos fallaron en este momento. Detalle: ${errors.joinToString(" | ")}",
            "ERROR"
        )
    }

    private fun postOpenAiCompatible(
        url: String,
        apiKey: String,
        models: List<String>,
        systemPrompt: String,
        userMessage: String,
        imageBase64: String?,
        extraHeaders: Map<String, String> = emptyMap()
    ): String {
        var lastError = "sin respuesta"
        for (modelId in models) {
            try {
                val messages = JSONArray()
                messages.put(JSONObject().put("role", "system").put("content", systemPrompt))
                for (turn in history.takeLast(8)) {
                    messages.put(JSONObject().put("role", turn.role).put("content", turn.text))
                }

                if (imageBase64 != null) {
                    val contentArr = JSONArray()
                    contentArr.put(JSONObject().put("type", "text").put("text", userMessage))
                    contentArr.put(
                        JSONObject()
                            .put("type", "image_url")
                            .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$imageBase64"))
                    )
                    messages.put(JSONObject().put("role", "user").put("content", contentArr))
                } else {
                    messages.put(JSONObject().put("role", "user").put("content", userMessage))
                }

                val payload = JSONObject()
                    .put("model", modelId)
                    .put("messages", messages)
                    .put("temperature", 0.7)
                    .put("max_tokens", 450)

                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $apiKey")
                    .header("Content-Type", "application/json")
                    .post(payload.toString().toRequestBody(jsonMedia))

                for ((k, v) in extraHeaders) {
                    reqBuilder.header(k, v)
                }

                val foundContent = client.newCall(reqBuilder.build()).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        lastError = "$modelId -> HTTP ${resp.code}"
                        return@use ""
                    }
                    val json = JSONObject(bodyStr)
                    val content = json.optJSONArray("choices")
                        ?.optJSONObject(0)
                        ?.optJSONObject("message")
                        ?.optString("content")
                        .orEmpty()
                    if (content.isNotBlank()) content else {
                        lastError = "$modelId -> respuesta vacía"
                        ""
                    }
                }
                if (foundContent.isNotBlank()) return foundContent
            } catch (e: Exception) {
                lastError = "$modelId -> ${e.message}"
            }
        }
        throw IllegalStateException(lastError)
    }

    private fun callGroq(systemPrompt: String, userMessage: String, imageBase64: String?): String {
        val candidateModels = if (imageBase64 != null) {
            listOf(
                "meta-llama/llama-4-scout-17b-16e-instruct",
                "qwen/qwen3.8-27b",
                "openai/gpt-oss-120b"
            )
        } else {
            listOf(
                "openai/gpt-oss-120b",
                "openai/gpt-oss-20b",
                "qwen/qwen3.8-27b",
                "meta-models/muse-spark-open"
            )
        }

        return postOpenAiCompatible(
            url = "https://api.groq.com/openai/v1/chat/completions",
            apiKey = settings.groqKey,
            models = candidateModels,
            systemPrompt = systemPrompt,
            userMessage = userMessage,
            imageBase64 = imageBase64
        )
    }

    private fun callGemini(systemPrompt: String, userMessage: String, imageBase64: String?): String {
        val candidateModels = listOf(
            "gemini-3.5-flash-lite",
            "gemini-3.8-flash",
            "gemini-2.5-flash-lite",
            "gemini-2.5-flash"
        )

        val contents = JSONArray()
        for (turn in history.takeLast(8)) {
            val geminiRole = if (turn.role == "assistant") "model" else "user"
            contents.put(
                JSONObject()
                    .put("role", geminiRole)
                    .put("parts", JSONArray().put(JSONObject().put("text", turn.text)))
            )
        }

        val currentParts = JSONArray()
        currentParts.put(JSONObject().put("text", userMessage))
        if (imageBase64 != null) {
            currentParts.put(
                JSONObject().put(
                    "inline_data",
                    JSONObject()
                        .put("mime_type", "image/jpeg")
                        .put("data", imageBase64)
                )
            )
        }
        contents.put(JSONObject().put("role", "user").put("parts", currentParts))

        val payload = JSONObject()
            .put(
                "system_instruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
            )
            .put("contents", contents)
            .put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))

        var lastError = "sin respuesta"
        for (modelId in candidateModels) {
            try {
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$modelId:generateContent?key=${settings.geminiKey}"
                val request = Request.Builder()
                    .url(url)
                    .header("Content-Type", "application/json")
                    .post(payload.toString().toRequestBody(jsonMedia))
                    .build()

                val geminiText = client.newCall(request).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        lastError = "$modelId -> HTTP ${resp.code}"
                        return@use ""
                    }
                    val json = JSONObject(bodyStr)
                    val parts = json.optJSONArray("candidates")
                        ?.optJSONObject(0)
                        ?.optJSONObject("content")
                        ?.optJSONArray("parts")
                    if (parts != null) {
                        val sb = StringBuilder()
                        for (i in 0 until parts.length()) {
                            val t = parts.optJSONObject(i)?.optString("text").orEmpty()
                            if (t.isNotBlank()) sb.append(t)
                        }
                        if (sb.isNotBlank()) sb.toString() else {
                            lastError = "$modelId -> sin texto"
                            ""
                        }
                    } else {
                        lastError = "$modelId -> sin texto"
                        ""
                    }
                }
                if (geminiText.isNotBlank()) return geminiText
            } catch (e: Exception) {
                lastError = "$modelId -> ${e.message}"
            }
        }
        throw IllegalStateException(lastError)
    }

    private fun callOpenRouter(systemPrompt: String, userMessage: String, imageBase64: String?): String {
        val candidateModels = if (imageBase64 != null) {
            listOf(
                "openrouter/free",
                "google/gemma-4-26b-a4b:free",
                "google/gemma-3-27b-it:free"
            )
        } else {
            listOf(
                "openrouter/free",
                "google/gemma-4-26b-a4b:free",
                "google/gemma-4-31b:free",
                "meta-llama/llama-3.3-70b-instruct:free"
            )
        }

        return postOpenAiCompatible(
            url = "https://openrouter.ai/api/v1/chat/completions",
            apiKey = settings.openRouterKey,
            models = candidateModels,
            systemPrompt = systemPrompt,
            userMessage = userMessage,
            imageBase64 = imageBase64,
            extraHeaders = mapOf(
                "HTTP-Referer" to "https://github.com/jarvis-android",
                "X-Title" to "JARVIS Android"
            )
        )
    }
}
