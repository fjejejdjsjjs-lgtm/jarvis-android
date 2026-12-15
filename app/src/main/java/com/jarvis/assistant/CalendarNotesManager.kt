package com.jarvis.assistant

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object CalendarNotesManager {

    private const val NOTES_PREFS = "jarvis_notes_prefs"
    private const val NOTES_KEY = "notes_json"

    // ===================== CALENDARIO =====================

    fun getUpcomingEvents(context: Context, daysAhead: Int = 7): String {
        if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CALENDAR
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return "No tengo permiso de Calendario todavía. Concede el permiso de Calendario en Ajustes para leer tus pendientes."
        }

        val startCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val endCal = (startCal.clone() as Calendar).apply {
            add(Calendar.DAY_OF_YEAR, daysAhead.coerceIn(1, 30))
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
        }

        val uriBuilder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(uriBuilder, startCal.timeInMillis)
        ContentUris.appendId(uriBuilder, endCal.timeInMillis)

        val projection = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION
        )

        val dateFmt = SimpleDateFormat("EEE d MMM", Locale("es", "MX"))
        val timeFmt = SimpleDateFormat("HH:mm", Locale("es", "MX"))
        val items = mutableListOf<String>()

        try {
            context.contentResolver.query(
                uriBuilder.build(),
                projection,
                null,
                null,
                "${CalendarContract.Instances.BEGIN} ASC"
            )?.use { cursor ->
                val titleIdx = cursor.getColumnIndex(CalendarContract.Instances.TITLE)
                val beginIdx = cursor.getColumnIndex(CalendarContract.Instances.BEGIN)
                val allDayIdx = cursor.getColumnIndex(CalendarContract.Instances.ALL_DAY)
                val locIdx = cursor.getColumnIndex(CalendarContract.Instances.EVENT_LOCATION)

                while (cursor.moveToNext() && items.size < 15) {
                    val title = cursor.getString(titleIdx)?.trim().orEmpty()
                    if (title.isBlank()) continue
                    val begin = cursor.getLong(beginIdx)
                    val allDay = cursor.getInt(allDayIdx) == 1
                    val loc = cursor.getString(locIdx)?.trim().orEmpty()
                    val dateLabel = dateFmt.format(Date(begin))
                    val timeLabel = if (allDay) "Todo el día" else timeFmt.format(Date(begin))
                    val locText = if (loc.isNotBlank()) " en $loc" else ""
                    items.add("- $dateLabel ($timeLabel): $title$locText")
                }
            }
        } catch (e: Exception) {
            return "No pude leer el calendario: ${e.message}"
        }

        return if (items.isEmpty()) {
            "No tienes eventos ni pendientes registrados en tu calendario para los próximos $daysAhead días."
        } else {
            "Pendientes del calendario (próximos $daysAhead días):\n" + items.joinToString("\n")
        }
    }

    fun createCalendarEvent(
        context: Context,
        title: String,
        dateStr: String,
        timeStr: String,
        description: String
    ): String {
        val startMillis = parseDateTimeMillis(dateStr, timeStr)
        val endMillis = startMillis + 60 * 60 * 1000L

        val hasWrite = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_CALENDAR
        ) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CALENDAR
            ) == PackageManager.PERMISSION_GRANTED

        if (hasWrite) {
            val calId = findPrimaryCalendarId(context)
            if (calId != null) {
                try {
                    val values = ContentValues().apply {
                        put(CalendarContract.Events.CALENDAR_ID, calId)
                        put(CalendarContract.Events.TITLE, title.ifBlank { "Pendiente de J.A.R.V.I.S." })
                        put(CalendarContract.Events.DESCRIPTION, description)
                        put(CalendarContract.Events.DTSTART, startMillis)
                        put(CalendarContract.Events.DTEND, endMillis)
                        put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
                    }
                    val inserted = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
                    if (inserted != null) {
                        val fmt = SimpleDateFormat("EEE d MMM 'a las' HH:mm", Locale("es", "MX"))
                        return "Evento '$title' agendado en tu calendario para ${fmt.format(Date(startMillis))}."
                    }
                } catch (_: Exception) {
                }
            }
        }

        // Respaldo: abrir la app de Calendario con los datos listos
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, title.ifBlank { "Pendiente" })
            putExtra(CalendarContract.Events.DESCRIPTION, description)
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMillis)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            "Calendario abierto con el evento '$title' listo para guardar."
        } catch (_: Exception) {
            "No pude abrir la app de Calendario."
        }
    }

    private fun findPrimaryCalendarId(context: Context): Long? {
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.IS_PRIMARY,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL
        )
        var fallbackId: Long? = null
        try {
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                projection,
                "${CalendarContract.Calendars.VISIBLE} = 1",
                null,
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(CalendarContract.Calendars._ID)
                val primaryIdx = cursor.getColumnIndex(CalendarContract.Calendars.IS_PRIMARY)
                val accessIdx = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL)
                while (cursor.moveToNext()) {
                    val access = cursor.getInt(accessIdx)
                    if (access < CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR) continue
                    val id = cursor.getLong(idIdx)
                    if (cursor.getInt(primaryIdx) == 1) return id
                    if (fallbackId == null) fallbackId = id
                }
            }
        } catch (_: Exception) {
        }
        return fallbackId
    }

    private fun parseDateTimeMillis(dateStr: String, timeStr: String): Long {
        val cal = Calendar.getInstance()
        val lowerDate = dateStr.trim().lowercase()
        when {
            lowerDate == "mañana" || lowerDate == "manana" -> cal.add(Calendar.DAY_OF_YEAR, 1)
            lowerDate == "pasado mañana" || lowerDate == "pasado manana" -> cal.add(Calendar.DAY_OF_YEAR, 2)
            Regex("\\d{4}-\\d{2}-\\d{2}").matches(lowerDate) -> {
                val parts = lowerDate.split("-")
                cal.set(Calendar.YEAR, parts[0].toInt())
                cal.set(Calendar.MONTH, parts[1].toInt() - 1)
                cal.set(Calendar.DAY_OF_MONTH, parts[2].toInt())
            }
        }

        val timeMatch = Regex("(\\d{1,2}):(\\d{2})").find(timeStr.trim())
        if (timeMatch != null) {
            cal.set(Calendar.HOUR_OF_DAY, timeMatch.groupValues[1].toInt().coerceIn(0, 23))
            cal.set(Calendar.MINUTE, timeMatch.groupValues[2].toInt().coerceIn(0, 59))
        } else {
            cal.add(Calendar.HOUR_OF_DAY, 1)
            cal.set(Calendar.MINUTE, 0)
        }
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    // ===================== NOTAS =====================

    fun createNote(context: Context, title: String, content: String, openExternalNotesApp: Boolean = true): String {
        val cleanTitle = title.trim().ifBlank { "Nota rápida" }
        val cleanContent = content.trim()
        val prefs = context.getSharedPreferences(NOTES_PREFS, Context.MODE_PRIVATE)
        val arr = try {
            JSONArray(prefs.getString(NOTES_KEY, "[]"))
        } catch (_: Exception) {
            JSONArray()
        }

        val now = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("es", "MX")).format(Date())
        val obj = JSONObject()
            .put("title", cleanTitle)
            .put("content", cleanContent)
            .put("date", now)
        arr.put(obj)
        prefs.edit().putString(NOTES_KEY, arr.toString()).apply()

        if (openExternalNotesApp) {
            sendToInstalledNotesApp(context, cleanTitle, cleanContent)
        }
        return "Nota '$cleanTitle' guardada en J.A.R.V.I.S. y enviada a tu app de notas."
    }

    private fun sendToInstalledNotesApp(context: Context, title: String, content: String) {
        val pm = context.packageManager
        val notePackages = listOf(
            "com.google.android.keep",
            "com.miui.notes",
            "com.samsung.android.app.notes",
            "com.coloros.note",
            "com.oneplus.note",
            "com.motorola.notes"
        )
        val fullText = if (content.isNotBlank()) "$title\n\n$content" else title

        for (pkg in notePackages) {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                setPackage(pkg)
                putExtra(Intent.EXTRA_SUBJECT, title)
                putExtra(Intent.EXTRA_TITLE, title)
                putExtra(Intent.EXTRA_TEXT, fullText)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(pm) != null) {
                try {
                    context.startActivity(intent)
                    return
                } catch (_: Exception) {
                }
            }
        }
    }

    fun getAllNotes(context: Context, filter: String = ""): String {
        val prefs = context.getSharedPreferences(NOTES_PREFS, Context.MODE_PRIVATE)
        val arr = try {
            JSONArray(prefs.getString(NOTES_KEY, "[]"))
        } catch (_: Exception) {
            JSONArray()
        }
        if (arr.length() == 0) {
            return "Aún no tienes notas guardadas en J.A.R.V.I.S."
        }
        val query = filter.trim().lowercase()
        val lines = mutableListOf<String>()
        for (i in arr.length() - 1 downTo 0) {
            val obj = arr.optJSONObject(i) ?: continue
            val t = obj.optString("title")
            val c = obj.optString("content")
            val d = obj.optString("date")
            if (query.isBlank() || t.lowercase().contains(query) || c.lowercase().contains(query)) {
                lines.add("- [$d] $t: $c")
            }
        }
        return if (lines.isEmpty()) {
            "No encontré notas que coincidan con '$filter'."
        } else {
            "Tus notas guardadas:\n" + lines.take(12).joinToString("\n")
        }
    }

    fun deleteNote(context: Context, titleQuery: String): String {
        val prefs = context.getSharedPreferences(NOTES_PREFS, Context.MODE_PRIVATE)
        val arr = try {
            JSONArray(prefs.getString(NOTES_KEY, "[]"))
        } catch (_: Exception) {
            JSONArray()
        }
        val query = titleQuery.trim().lowercase()
        val newArr = JSONArray()
        var removed = false
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val t = obj.optString("title").lowercase()
            val c = obj.optString("content").lowercase()
            if (!removed && (t.contains(query) || c.contains(query))) {
                removed = true
            } else {
                newArr.put(obj)
            }
        }
        prefs.edit().putString(NOTES_KEY, newArr.toString()).apply()
        return if (removed) "Nota eliminada." else "No encontré ninguna nota con '$titleQuery'."
    }
}
