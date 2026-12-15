package com.jarvis.assistant

import android.Manifest
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import java.net.URLEncoder

data class ActionCommand(
    val type: String,
    val args: List<String>
)

data class ParsedResponse(
    val spokenText: String,
    val actions: List<ActionCommand>
)

object ActionExecutor {

    private val actionRegex = Regex("\\[ACCION:([A-Z_]+)\\|([^\\]]+)\\]")

    fun parseResponse(rawReply: String): ParsedResponse {
        val matches = actionRegex.findAll(rawReply).toList()
        if (matches.isEmpty()) {
            return ParsedResponse(cleanSpeech(rawReply), emptyList())
        }
        val commands = mutableListOf<ActionCommand>()
        var cleaned = rawReply
        for (m in matches) {
            val type = m.groupValues[1].trim()
            val args = m.groupValues[2].split("|").map { it.trim() }
            commands.add(ActionCommand(type, args))
            cleaned = cleaned.replace(m.value, "")
        }
        return ParsedResponse(cleanSpeech(cleaned), commands)
    }

    private fun cleanSpeech(text: String): String {
        return text
            .replace(Regex("[*_#`]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun execute(context: Context, action: ActionCommand): String {
        val args = action.args
        return when (action.type) {
            "ABRIR_APP" -> openAppByName(context, args.getOrNull(0).orEmpty())
            "WHATSAPP" -> handleWhatsApp(
                context,
                args.getOrNull(0).orEmpty(),
                args.getOrNull(1).orEmpty(),
                args.getOrNull(2)?.uppercase() == "SI"
            )
            "ENVIAR_MENSAJE" -> sendPreparedMessageNow()
            "ESCRIBIR_TEXTO" -> typeOnScreen(
                args.getOrNull(0).orEmpty(),
                args.getOrNull(1)?.uppercase() == "SI"
            )
            "TOCAR_TEXTO" -> {
                val label = args.getOrNull(0).orEmpty()
                val ok = JarvisAccessibilityService.instance?.clickByText(label) ?: false
                if (ok) "Seleccionado '$label'."
                else "No encontré '$label' en pantalla o falta activar Accesibilidad."
            }
            "DESLIZAR" -> {
                val dir = args.getOrNull(0).orEmpty()
                val ok = JarvisAccessibilityService.instance?.performSwipe(dir) ?: false
                if (ok) "Deslizado hacia $dir."
                else "Activa Accesibilidad para deslizar pantallas."
            }
            "REPRODUCIR", "BUSCAR_EN_APP" -> playOrSearchInApp(
                context,
                args.getOrNull(0).orEmpty(),
                args.getOrNull(1).orEmpty()
            )
            "CONTROL_MEDIA" -> controlMedia(context, args.getOrNull(0).orEmpty())
            "CREAR_EVENTO" -> CalendarNotesManager.createCalendarEvent(
                context,
                args.getOrNull(0).orEmpty(),
                args.getOrNull(1).orEmpty(),
                args.getOrNull(2).orEmpty(),
                args.getOrNull(3).orEmpty()
            )
            "CREAR_NOTA" -> CalendarNotesManager.createNote(
                context,
                args.getOrNull(0).orEmpty(),
                args.getOrNull(1).orEmpty(),
                openExternalNotesApp = true
            )
            "BORRAR_NOTA" -> CalendarNotesManager.deleteNote(context, args.getOrNull(0).orEmpty())
            "LLAMAR" -> makeCallNow(context, args.getOrNull(0).orEmpty())
            "TOMAR_FOTO" -> openCameraToTakePhoto(context, args.getOrNull(0)?.uppercase() == "AUTO")
            "LINTERNA" -> toggleFlashlight(context, args.getOrNull(0)?.uppercase() != "OFF")
            "BUSCAR_YOUTUBE" -> playOrSearchInApp(context, "YouTube", args.getOrNull(0).orEmpty())
            "BUSCAR_MAPS" -> openMapsSearch(context, args.getOrNull(0).orEmpty())
            "ABRIR_URL" -> openUrl(context, args.getOrNull(0).orEmpty())
            "ALARMA" -> setAlarm(
                context,
                args.getOrNull(0)?.toIntOrNull() ?: 8,
                args.getOrNull(1)?.toIntOrNull() ?: 0,
                args.getOrNull(2) ?: "Alarma de J.A.R.V.I.S."
            )
            "TEMPORIZADOR" -> setTimer(
                context,
                args.getOrNull(0)?.toIntOrNull() ?: 60,
                args.getOrNull(1) ?: "Temporizador de J.A.R.V.I.S."
            )
            "NAVEGAR" -> {
                val dir = args.getOrNull(0).orEmpty()
                val ok = JarvisAccessibilityService.instance?.navigate(dir) ?: false
                if (ok) "Navegación ejecutada: $dir"
                else "Activa Accesibilidad en Ajustes para navegar entre apps."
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

    private fun handleWhatsApp(
        context: Context,
        target: String,
        message: String,
        autoSend: Boolean
    ): String {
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

        if (autoSend && !phone.isNullOrBlank()) {
            Handler(Looper.getMainLooper()).postDelayed({
                JarvisAccessibilityService.instance?.clickSendButtonNow()
            }, 1900L)
            return "Abriendo WhatsApp para $target y enviando tu mensaje."
        }
        return "Mensaje redactado para $target. Di 'enviar' cuando quieras que lo mande."
    }

    private fun sendPreparedMessageNow(): String {
        val acc = JarvisAccessibilityService.instance
            ?: return "Activa Accesibilidad en Ajustes para poder pulsar Enviar."
        return if (acc.clickSendButtonNow()) {
            "Mensaje enviado."
        } else {
            "No encontré el botón de enviar en la pantalla actual."
        }
    }

    private fun typeOnScreen(text: String, submitAfter: Boolean): String {
        val acc = JarvisAccessibilityService.instance
            ?: return "Activa Accesibilidad en Ajustes para escribir en otras apps."
        return if (acc.typeTextInActiveOrFirstField(text, submitAfter)) {
            "Texto escrito en pantalla."
        } else {
            "No encontré un campo de texto abierto en esta pantalla."
        }
    }

    private fun playOrSearchInApp(context: Context, appName: String, query: String): String {
        val lowerApp = appName.lowercase()

        // 1. Spotify: usa intent nativo de reproducción por búsqueda + respaldo Accesibilidad
        if (lowerApp.contains("spotify")) {
            val spotifyIntent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                setPackage("com.spotify.music")
                putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                putExtra(SearchManager.QUERY, query)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return try {
                context.startActivity(spotifyIntent)
                "Reproduciendo '$query' en Spotify."
            } catch (_: Exception) {
                openAppByName(context, "Spotify")
                if (query.isNotBlank()) {
                    JarvisAccessibilityService.instance?.searchAndPlayInApp(query, autoPlay = true)
                }
                "Abriendo Spotify y buscando '$query'."
            }
        }

        // 2. YouTube Music
        if (lowerApp.contains("youtube music")) {
            val ytmIntent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                setPackage("com.google.android.apps.youtube.music")
                putExtra(SearchManager.QUERY, query)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return try {
                context.startActivity(ytmIntent)
                "Reproduciendo '$query' en YouTube Music."
            } catch (_: Exception) {
                openAppByName(context, "YouTube Music")
                if (query.isNotBlank()) {
                    JarvisAccessibilityService.instance?.searchAndPlayInApp(query, autoPlay = true)
                }
                "Buscando '$query' en YouTube Music."
            }
        }

        // 3. YouTube
        if (lowerApp.contains("youtube")) {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val ytIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://www.youtube.com/results?search_query=$encoded")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(ytIntent)
            if (query.isNotBlank()) {
                Handler(Looper.getMainLooper()).postDelayed({
                    JarvisAccessibilityService.instance?.clickByText(query.split(" ").firstOrNull().orEmpty())
                }, 2200L)
            }
            return "Buscando y reproduciendo '$query' en YouTube."
        }

        // 4. Netflix o cualquier otra app instalada
        openAppByName(context, appName)
        if (query.isNotBlank()) {
            JarvisAccessibilityService.instance?.searchAndPlayInApp(query, autoPlay = true, delayMs = 1700L)
            return "Abriendo $appName para buscar y reproducir '$query'."
        }
        return "Abriendo $appName."
    }

    private fun controlMedia(context: Context, command: String): String {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return when (command.uppercase()) {
            "PLAY_PAUSA", "PAUSA", "PAUSAR", "REPRODUCIR", "PLAY" -> {
                sendMediaKey(audio, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                "Reproducción alternada."
            }
            "SIGUIENTE", "NEXT" -> {
                sendMediaKey(audio, KeyEvent.KEYCODE_MEDIA_NEXT)
                "Saltando a la siguiente pista."
            }
            "ANTERIOR", "PREV" -> {
                sendMediaKey(audio, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                "Regresando a la pista anterior."
            }
            "SUBIR_VOL", "SUBIR" -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
                "Volumen subido."
            }
            "BAJAR_VOL", "BAJAR" -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
                "Volumen bajado."
            }
            "SILENCIAR", "MUTE" -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                "Audio silenciado."
            }
            else -> "Comando multimedia no reconocido."
        }
    }

    private fun sendMediaKey(audio: AudioManager, keyCode: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    private fun makeCallNow(context: Context, target: String): String {
        val phone = resolvePhoneNumber(context, target) ?: target.replace(Regex("[^0-9+]"), "")
        if (phone.isBlank()) return "No encontré el número de $target en tus contactos."

        val canCallDirect = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        return try {
            if (canCallDirect) {
                val callIntent = Intent(Intent.ACTION_CALL, Uri.parse("tel:$phone")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(callIntent)
                "Llamando a $target."
            } else {
                val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(dialIntent)
                "Abriendo marcador para llamar a $target."
            }
        } catch (_: Exception) {
            val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(dialIntent)
            "Marcador abierto para $target."
        }
    }

    private fun openCameraToTakePhoto(context: Context, autoShoot: Boolean): String {
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            if (autoShoot) {
                JarvisAccessibilityService.instance?.clickCameraShutterDelayed(2200L)
                "Cámara abierta, tomando foto automáticamente."
            } else {
                "Cámara abierta para tomar la foto."
            }
        } catch (_: Exception) {
            openAppByName(context, "Cámara")
        }
    }

    private fun toggleFlashlight(context: Context, turnOn: Boolean): String {
        return try {
            val camManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = camManager.cameraIdList.firstOrNull() ?: return "No se detectó flash."
            camManager.setTorchMode(cameraId, turnOn)
            if (turnOn) "Linterna encendida." else "Linterna apagada."
        } catch (_: Exception) {
            "No pude controlar la linterna (cierra la cámara en vivo primero si está abierta)."
        }
    }

    private fun openMapsSearch(context: Context, query: String): String {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$encoded")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return "Abriendo ubicación en Google Maps."
    }

    private fun openUrl(context: Context, rawUrl: String): String {
        val url = if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) rawUrl else "https://$rawUrl"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return "Abriendo $url."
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
            "No se pudo abrir el reloj para crear la alarma."
        }
    }

    private fun setTimer(context: Context, seconds: Int, label: String): String {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds.coerceAtLeast(1))
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            "Temporizador de $seconds segundos iniciado."
        } catch (_: Exception) {
            "No se pudo iniciar el temporizador."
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
