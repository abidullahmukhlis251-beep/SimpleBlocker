package com.example.simpleblocker

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.util.UUID

data class AllowedContact(
    val name: String,
    val rawNumber: String,
    val normalizedNumber: String
)

data class BlockedCallLog(
    val id: String,
    val number: String,
    val timestamp: Long
)

object BlockerPrefs {
    private const val PREF_NAME = "blocker_prefs"
    private const val KEY_ENABLED = "is_enabled"
    private const val KEY_CONTACTS = "allowed_contacts"
    private const val KEY_BLOCKED_LOGS = "blocked_logs"
    private const val MAX_LOGS = 100

    fun normalizeNumber(raw: String): String {
        val sb = StringBuilder()
        for (ch in raw) {
            val digit = Character.digit(ch, 10)
            if (digit in 0..9) {
                sb.append(digit)
            }
        }
        val digits = sb.toString()
        return if (digits.length >= 10) digits.takeLast(10) else digits.trimStart('0')
    }

    fun registerListener(
        context: Context,
        listener: SharedPreferences.OnSharedPreferenceChangeListener
    ) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(
        context: Context,
        listener: SharedPreferences.OnSharedPreferenceChangeListener
    ) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(listener)
    }

    fun isEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_ENABLED, false)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun getContacts(context: Context): List<AllowedContact> {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val jsonStr = prefs.getString(KEY_CONTACTS, "[]") ?: "[]"
        val array = JSONArray(jsonStr)
        val list = mutableListOf<AllowedContact>()
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            list.add(
                AllowedContact(
                    name = obj.optString("name", "بدون نام"),
                    rawNumber = obj.optString("rawNumber", ""),
                    normalizedNumber = obj.optString("normalizedNumber", "")
                )
            )
        }
        return list
    }

    fun getAllowedNormalizedNumbers(context: Context): Set<String> {
        return getContacts(context)
            .map { it.normalizedNumber }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    fun addContact(context: Context, name: String, rawNumber: String): List<AllowedContact> {
        return addContactsBulk(context, listOf(name to rawNumber)).first
    }

    fun addContactsBulk(
        context: Context,
        newEntries: List<Pair<String, String>>
    ): Pair<List<AllowedContact>, Int> {
        val current = getContacts(context).toMutableList()
        val existingNormalized = current.map { it.normalizedNumber }.toMutableSet()
        var addedCount = 0

        for ((name, rawNumber) in newEntries) {
            val normalized = normalizeNumber(rawNumber)
            if (normalized.isNotEmpty() && existingNormalized.add(normalized)) {
                current.add(
                    AllowedContact(
                        name = name.ifBlank { rawNumber },
                        rawNumber = rawNumber,
                        normalizedNumber = normalized
                    )
                )
                addedCount++
            }
        }

        if (addedCount > 0) {
            saveContacts(context, current)
        }
        return current to addedCount
    }

    fun importFromVcf(
        context: Context,
        inputStream: InputStream
    ): Pair<List<AllowedContact>, Int> {
        val rawLines = BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8)).readLines()

        val unfolded = mutableListOf<String>()
        for (rawLine in rawLines) {
            if (unfolded.isNotEmpty()) {
                val last = unfolded.last()
                if (rawLine.startsWith(" ") || rawLine.startsWith("\t")) {
                    unfolded[unfolded.lastIndex] = last + rawLine.substring(1)
                    continue
                } else if (last.endsWith("=") && last.uppercase().contains("QUOTED-PRINTABLE")) {
                    unfolded[unfolded.lastIndex] = last.dropLast(1) + rawLine
                    continue
                }
            }
            unfolded.add(rawLine)
        }

        val parsedEntries = mutableListOf<Pair<String, String>>()
        var inCard = false
        var fnName = ""
        var nName = ""
        val numbers = mutableListOf<String>()

        for (line in unfolded) {
            val trimmed = line.trim()
            if (trimmed.equals("BEGIN:VCARD", ignoreCase = true)) {
                inCard = true
                fnName = ""
                nName = ""
                numbers.clear()
                continue
            }
            if (trimmed.equals("END:VCARD", ignoreCase = true)) {
                if (inCard) {
                    val finalName = fnName.ifBlank { nName }
                    for (num in numbers) {
                        parsedEntries.add(finalName to num)
                    }
                }
                inCard = false
                continue
            }
            if (!inCard) continue

            val colonIdx = line.indexOf(':')
            if (colonIdx <= 0) continue

            val rawHeader = line.substring(0, colonIdx).trim()
            val rawValue = line.substring(colonIdx + 1).trim()
            val headerUpper = rawHeader.uppercase()
            val isQp = headerUpper.contains("QUOTED-PRINTABLE")
            val propName = headerUpper.substringBefore(';').substringAfterLast('.')

            when (propName) {
                "FN" -> {
                    fnName = (if (isQp) decodeQuotedPrintable(rawValue) else rawValue).trim()
                }
                "N" -> {
                    val decoded = if (isQp) decodeQuotedPrintable(rawValue) else rawValue
                    val parts = decoded.split(";").map { it.trim() }.filter { it.isNotEmpty() }
                    nName = if (parts.size >= 2) {
                        "${parts[1]} ${parts[0]}"
                    } else {
                        parts.joinToString(" ")
                    }
                }
                "TEL" -> {
                    val cleanTel = rawValue.let {
                        if (it.startsWith("tel:", ignoreCase = true)) it.substring(4) else it
                    }.trim()
                    if (cleanTel.isNotBlank()) {
                        numbers.add(cleanTel)
                    }
                }
            }
        }

        return addContactsBulk(context, parsedEntries)
    }

    private fun decodeQuotedPrintable(input: String): String {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (c == '=' && i + 2 < input.length) {
                val hex = input.substring(i + 1, i + 3)
                val byteVal = hex.toIntOrNull(16)
                if (byteVal != null) {
                    out.write(byteVal)
                    i += 3
                    continue
                }
            }
            val bytes = c.toString().toByteArray(Charsets.UTF_8)
            out.write(bytes, 0, bytes.size)
            i++
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    fun removeContact(context: Context, normalizedNumber: String): List<AllowedContact> {
        val updated = getContacts(context).filterNot { it.normalizedNumber == normalizedNumber }
        saveContacts(context, updated)
        return updated
    }

    private fun saveContacts(context: Context, list: List<AllowedContact>) {
        val array = JSONArray()
        list.forEach { contact ->
            val obj = JSONObject().apply {
                put("name", contact.name)
                put("rawNumber", contact.rawNumber)
                put("normalizedNumber", contact.normalizedNumber)
            }
            array.put(obj)
        }
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_CONTACTS, array.toString()).apply()
    }

    fun getBlockedLogs(context: Context): List<BlockedCallLog> {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val jsonStr = prefs.getString(KEY_BLOCKED_LOGS, "[]") ?: "[]"
        val array = JSONArray(jsonStr)
        val list = mutableListOf<BlockedCallLog>()
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            list.add(
                BlockedCallLog(
                    id = obj.optString("id", UUID.randomUUID().toString()),
                    number = obj.optString("number", "شماره مخفی"),
                    timestamp = obj.optLong("timestamp", 0L)
                )
            )
        }
        return list
    }

    fun addBlockedLog(context: Context, rawNumber: String) {
        val displayNumber = rawNumber.trim().ifEmpty { "شماره مخفی" }
        val current = getBlockedLogs(context).toMutableList()
        val now = System.currentTimeMillis()

        // جلوگیری از ثبت تکراری یک تماس در بازه ۵ ثانیه
        val lastLog = current.firstOrNull()
        if (lastLog != null && lastLog.number == displayNumber && (now - lastLog.timestamp) < 5000L) {
            return
        }

        current.add(
            0,
            BlockedCallLog(
                id = UUID.randomUUID().toString(),
                number = displayNumber,
                timestamp = now
            )
        )

        val trimmed = if (current.size > MAX_LOGS) current.take(MAX_LOGS) else current
        saveBlockedLogs(context, trimmed)
    }

    fun removeBlockedLog(context: Context, id: String): List<BlockedCallLog> {
        val updated = getBlockedLogs(context).filterNot { it.id == id }
        saveBlockedLogs(context, updated)
        return updated
    }

    fun clearBlockedLogs(context: Context) {
        saveBlockedLogs(context, emptyList())
    }

    private fun saveBlockedLogs(context: Context, list: List<BlockedCallLog>) {
        val array = JSONArray()
        list.forEach { log ->
            val obj = JSONObject().apply {
                put("id", log.id)
                put("number", log.number)
                put("timestamp", log.timestamp)
            }
            array.put(obj)
        }
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_BLOCKED_LOGS, array.toString()).apply()
    }
}
