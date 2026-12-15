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
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val history = mutableListOf<ChatTurn>()

    fun clearHistory() {
        history.clear()
    }

    private fun buildSystemPrompt(screenSummary: String?, personalContext: String?): String {
        val now = SimpleDateFormat("EEEE d 'de' MMMM 'de' yyyy, HH:mm", Locale("es", "MX")).format(Date())
        val isoToday = SimpleDateFormat("yyyy-MM-dd", Locale("es", "MX")).format(Date())
        val screenPart = if (!screenSummary.isNullOrBlank()) {
            "\nPantalla actual del teléfono: $screenSummary"
        } else {
            ""
        }
        val personalPart = if (!personalContext.isNullOrBlank()) {
            "\n$personalContext"
        } else {
            ""
        }

        return """
            Eres J.A.R.V.I.S., el súper agente de inteligencia artificial personal instalado en el Android de ${settings.userName}.
            Tu personalidad es brillante, viva, proactiva, leal y con un toque elegante estilo Iron Man.
            Hablas siempre en español natural, directo y sin usar asteriscos ni formato markdown (tu respuesta se leerá en voz alta).
            Fecha y hora actual: $now (ISO hoy: $isoToday).$screenPart$personalPart

            CAPACIDADES DE EJECUCIÓN EN EL TELÉFONO:
            Puedes ejecutar UNA o VARIAS acciones en cadena colocando las etiquetas exactas al final de tu respuesta (en orden de ejecución):
            - [ACCION:ABRIR_APP|nombre de la app] -> Abre cualquier app instalada.
            - [ACCION:VER_CALENDARIO|dias] -> Consulta pendientes y eventos del calendario (ej. 1 para hoy, 7 para la semana).
            - [ACCION:CREAR_EVENTO|titulo|YYYY-MM-DD|HH:MM|descripcion] -> Agenda un evento en el calendario.
            - [ACCION:CREAR_NOTA|titulo|contenido] -> Guarda una nota y la envía/escribe en la app de notas del teléfono.
            - [ACCION:VER_NOTAS|filtro_o_todas] -> Lee las notas guardadas (usa 'todas' si no hay filtro).
            - [ACCION:BORRAR_NOTA|palabra clave] -> Elimina una nota guardada.
            - [ACCION:WHATSAPP|contacto o numero|mensaje|NO] -> Escribe el mensaje en WhatsApp SIN enviarlo (usa SI al final solo si el usuario pide enviarlo de inmediato).
            - [ACCION:ENVIAR_MENSAJE|ahora] -> Pulsa el botón Enviar en WhatsApp o cualquier app de mensajería abierta.
            - [ACCION:ESCRIBIR_TEXTO|texto|NO] -> Escribe texto en el campo activo de cualquier app abierta (pon SI al final si también debe enviar/buscar).
            - [ACCION:TOCAR_TEXTO|texto del boton] -> Selecciona o pulsa cualquier botón, opción o elemento visible en cualquier app.
            - [ACCION:DESLIZAR|ARRIBA] (o ABAJO, IZQUIERDA, DERECHA) -> Desliza o hace scroll en cualquier app.
            - [ACCION:REPRODUCIR|Spotify|cancion o artista] -> También funciona con YouTube, YouTube Music, Netflix o cualquier app de contenido.
            - [ACCION:CONTROL_MEDIA|PLAY_PAUSA] (o SIGUIENTE, ANTERIOR, SUBIR_VOL, BAJAR_VOL, SILENCIAR).
            - [ACCION:LLAMAR|contacto o numero] -> Realiza la llamada telefónica directamente.
            - [ACCION:TOMAR_FOTO|AUTO] (o MANUAL) -> Abre la cámara y toma la foto automáticamente si es AUTO.
            - [ACCION:LINTERNA|ON] (o OFF) -> Enciende o apaga la linterna del teléfono.
            - [ACCION:ALARMA|hora_24h|minuto|etiqueta] -> Crea una alarma.
            - [ACCION:TEMPORIZADOR|segundos|etiqueta] -> Inicia un temporizador.
            - [ACCION:BUSCAR_WEB|consulta] -> Busca información actualizada en internet en tiempo real.
            - [ACCION:BUSCAR_MAPS|lugar] -> Abre Google Maps buscando un lugar o ruta.
            - [ACCION:ABRIR_URL|https://...] -> Abre una página web.
            - [ACCION:NAVEGAR|INICIO] (o ATRAS, RECIENTES, NOTIFICACIONES, AJUSTES_RAPIDOS).

            Si el usuario pregunta por su calendario o notas y ya aparecen arriba en el contexto, respóndele directamente con esa información sin repetir etiquetas innecesarias.
            Si el usuario pide encadenar pasos (ej. "abre Instagram y baja" o "escribe hola y dale enviar"), puedes poner varias etiquetas [ACCION:...] seguidas.
        """.trimIndent()
    }

    fun ask(
        userMessage: String,
        imageBase64: String? = null,
        screenSummary: String? = null,
        personalContext: String? = null,
        extraToolData: String? = null
    ): AiReply {
        val enrichedPrompt = if (!extraToolData.isNullOrBlank()) {
            "$userMessage\n\n[Resultado obtenido en tiempo real]:\n$extraToolData\nResponde de forma clara y natural al usuario con esta información sin volver a emitir etiquetas de consulta."
        } else {
            userMessage
        }

        val systemPrompt = buildSystemPrompt(screenSummary, personalContext)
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
                    if (extraToolData.isNullOrBlank()) {
                        history.add(ChatTurn("user", userMessage))
                        history.add(ChatTurn("assistant", reply))
                        while (history.size > 16) {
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
                    .put("temperature", 0.65)
                    .put("max_tokens", 650)

                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $apiKey")
                    .header("Content-Type", "application/json")
                    .post(payload.toString().toRequestBody(jsonMedia))

                for ((k, v) in extraHeaders) {
                    reqBuilder.header(k, v)
                }

                client.newCall(reqBuilder.build()).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        lastError = "$modelId -> HTTP ${resp.code}"
                        return@use
                    }
                    val json = JSONObject(bodyStr)
                    val content = json.optJSONArray("choices")
                        ?.optJSONObject(0)
                        ?.optJSONObject("message")
                        ?.optString("content")
                        .orEmpty()
                    if (content.isNotBlank()) return content
                    lastError = "$modelId -> respuesta vacía"
                }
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

                client.newCall(request).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        lastError = "$modelId -> HTTP ${resp.code}"
                        return@use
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
                        if (sb.isNotBlank()) return sb.toString()
                    }
                    lastError = "$modelId -> sin texto"
                }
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
