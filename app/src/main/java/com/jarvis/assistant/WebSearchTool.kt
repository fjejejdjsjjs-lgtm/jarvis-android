package com.jarvis.assistant

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object WebSearchTool {
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    fun searchLive(query: String): String {
        val results = StringBuilder()
        val encoded = URLEncoder.encode(query, "UTF-8")

        // 1. DuckDuckGo Instant Answer API (gratuito, sin API key)
        try {
            val ddgReq = Request.Builder()
                .url("https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1&kl=mx-es")
                .header("User-Agent", "JarvisAndroid/1.0")
                .build()
            client.newCall(ddgReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    val json = JSONObject(body)
                    val abstractText = json.optString("AbstractText")
                    if (abstractText.isNotBlank()) {
                        results.append("Resumen web: ").append(abstractText).append("\n")
                    }
                    val related = json.optJSONArray("RelatedTopics")
                    if (related != null) {
                        var count = 0
                        for (i in 0 until related.length()) {
                            if (count >= 3) break
                            val item = related.optJSONObject(i) ?: continue
                            val text = item.optString("Text")
                            if (text.isNotBlank()) {
                                results.append("- ").append(text).append("\n")
                                count++
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }

        // 2. Wikipedia en Español API (gratuito, datos actualizados)
        try {
            val wikiReq = Request.Builder()
                .url("https://es.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encoded&utf8=&format=json&srlimit=3")
                .header("User-Agent", "JarvisAndroid/1.0")
                .build()
            client.newCall(wikiReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    val searchArr = JSONObject(body)
                        .optJSONObject("query")
                        ?.optJSONArray("search")
                    if (searchArr != null) {
                        for (i in 0 until searchArr.length()) {
                            val obj = searchArr.optJSONObject(i) ?: continue
                            val title = obj.optString("title")
                            val snippet = obj.optString("snippet")
                                .replace(Regex("<[^>]*>"), "")
                                .replace("&quot;", "\"")
                                .replace("&amp;", "&")
                            if (title.isNotBlank()) {
                                results.append("Wikipedia ($title): $snippet\n")
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }

        return if (results.isBlank()) {
            "No se encontraron resultados instantáneos para '$query'."
        } else {
            results.toString().take(2200)
        }
    }
}
