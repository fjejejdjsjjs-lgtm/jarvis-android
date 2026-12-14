package com.jarvis.assistant

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract
import java.net.URLEncoder

data class ParsedAction(
    val spokenText: String,
    val actionType: String?,
    val args: List<String>
)

object ActionExecutor {

    private val actionRegex = Regex("\\[ACCION:([A-Z_]+)\\|([^\\]]+)\\]")

    fun parseResponse(rawReply: String): ParsedAction {
        val match = actionRegex.find(rawReply)
        if (match == null) {
            return ParsedAction(cleanSpeech(rawReply), null, emptyList())
        }
        val type = match.groupValues[1].trim()
        val args = match.groupValues[2].split("|").map { it.trim() }
        val spoken = cleanSpeech(rawReply.replace(match.value, ""))
        return ParsedAction(spoken, type, args)
    }

    private fun cleanSpeech(text: String): String {
        return text
            .replace(Regex("[*_#`]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun execute(context: Context, actionType: String, args: List<String>): String {
        return when (actionType) {
            "ABRIR_APP" -> openAppByName(context, args.getOrNull(0).orEmpty())
            "WHATSAPP" -> sendWhatsApp(
                context,
                args.getOrNull(0).orEmpty(),
                args.getOrNull(1).orEmpty()
            )
            "BUSCAR_YOUTUBE" -> openYouTubeSearch(context, args.getOrNull(0).orEmpty())
            "BUSCAR_MAPS" -> openMapsSearch(context, args.getOrNull(0).orEmpty())
            "LLAMAR" -> dialContact(context, args.getOrNull(0).orEmpty())
            "ALARMA" -> setAlarm(
                context,
                args.getOrNull(0)?.toIntOrNull() ?: 8,
                args.getOrNull(1)?.toIntOrNull() ?: 0,
                args.getOrNull(2) ?: "Alarma de J.A.R.V.I.S."
            )
            "NAVEGAR" -> {
                val dir = args.getOrNull(0).orEmpty()
                val ok = JarvisAccessibilityService.instance?.navigate(dir) ?: false
                if (ok) "Navegación ejecutada: $dir"
                else "Activa el servicio de Accesibilidad en Ajustes para navegar entre apps."
            }
            "TOCAR_TEXTO" -> {
                val label = args.getOrNull(0).orEmpty()
                val ok = JarvisAccessibilityService.instance?.clickByText(label) ?: false
                if (ok) "Botón '$label' presionado."
                else "No encontré '$label' en pantalla o falta activar Accesibilidad."
            }
            else -> ""
        }
    }

    private fun openAppByName(context: Context, appQuery: String): String {
        if (appQuery.isBlank()) return "No especificaste qué aplicación abrir."
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val apps = pm.queryIntentActivities(mainIntent, 0)
        val normalizedQuery = appQuery.lowercase()

        var bestPackage: String? = null
        var bestLabel = ""

        for (info in apps) {
            val label = info.loadLabel(pm).toString()
            val lowerLabel = label.lowercase()
            if (lowerLabel == normalizedQuery) {
                bestPackage = info.activityInfo.packageName
                bestLabel = label
                break
            }
            if (lowerLabel.contains(normalizedQuery) || normalizedQuery.contains(lowerLabel)) {
                bestPackage = info.activityInfo.packageName
                bestLabel = label
            }
        }

        if (bestPackage != null) {
            val launchIntent = pm.getLaunchIntentForPackage(bestPackage)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launchIntent)
                return "Abriendo $bestLabel."
            }
        }
        return "No encontré la aplicación '$appQuery' instalada."
    }

    private fun sendWhatsApp(context: Context, target: String, message: String): String {
        val phone = resolvePhoneNumber(context, target)
        val encodedMsg = URLEncoder.encode(message, "UTF-8")

        val uri = if (!phone.isNullOrBlank()) {
            val digits = phone.replace(Regex("[^0-9]"), "")
            val fullNumber = if (digits.length == 10) "52$digits" else digits
            Uri.parse("https://api.whatsapp.com/send?phone=$fullNumber&text=$encodedMsg")
        } else {
            Uri.parse("https://api.whatsapp.com/send?text=$encodedMsg")
        }

        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)

        // Si Accesibilidad está activa y tenemos destinatario directo, pulsa Enviar automáticamente
        if (!phone.isNullOrBlank() && JarvisAccessibilityService.instance != null) {
            JarvisAccessibilityService.instance?.clickWhatsAppSendDelayed(1700L)
            return "Abriendo WhatsApp para $target y enviando mensaje."
        }
        return "Abriendo WhatsApp con tu mensaje listo."
    }

    private fun dialContact(context: Context, target: String): String {
        val phone = resolvePhoneNumber(context, target) ?: target.replace(Regex("[^0-9+]"), "")
        if (phone.isBlank()) return "No encontré el número de $target."
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return "Preparando llamada a $target."
    }

    private fun openYouTubeSearch(context: Context, query: String): String {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=$encoded")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return "Buscando '$query' en YouTube."
    }

    private fun openMapsSearch(context: Context, query: String): String {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$encoded")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return "Abriendo ubicación en Google Maps."
    }

    private fun setAlarm(context: Context, hour: Int, minute: Int, label: String): String {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour.coerceIn(0, 23))
            putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            "Alarma programada a las $hour:${minute.toString().padStart(2, '0')}."
        } catch (_: Exception) {
            "No se pudo abrir la app de reloj para crear la alarma."
        }
    }

    private fun resolvePhoneNumber(context: Context, nameOrNumber: String): String? {
        val rawDigits = nameOrNumber.replace(Regex("[^0-9]"), "")
        if (rawDigits.length >= 10) return rawDigits

        return try {
            val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val query = nameOrNumber.lowercase()
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIdx)?.lowercase().orEmpty()
                    val num = cursor.getString(numIdx).orEmpty()
                    if (name.contains(query) && num.isNotBlank()) {
                        return num
                    }
                }
            }
            null
        } catch (_: SecurityException) {
            null
        }
    }
}
