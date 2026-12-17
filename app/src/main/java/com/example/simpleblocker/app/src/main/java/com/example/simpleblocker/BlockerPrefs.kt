package com.example.simpleblocker

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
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
        val digits = raw.filter { it.isDigit() }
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
        val normalized = normalizeNumber(rawNumber)
        if (normalized.isEmpty()) return getContacts(context)

        val current = getContacts(context).toMutableList()
        if (current.none { it.normalizedNumber == normalized }) {
            current.add(AllowedContact(name.ifBlank { rawNumber }, rawNumber, normalized))
            saveContacts(context, current)
        }
        return current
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

        current.add(
            0,
            BlockedCallLog(
                id = UUID.randomUUID().toString(),
                number = displayNumber,
                timestamp = System.currentTimeMillis()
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
