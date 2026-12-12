package com.bitsaje.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.bitsaje.app.model.CampaignHistoryBatch
import com.bitsaje.app.model.DeliveryStatus
import com.bitsaje.app.model.PhoneFormatMode
import com.bitsaje.app.model.SimDispatchStrategy
import com.bitsaje.app.model.TeamContact
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

private val Context.bitsajeDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "bitsaje_greyhound_store"
)

object ContactListParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseBulkInput(rawInput: String): List<TeamContact> {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return emptyList()

        if (trimmed.startsWith("[")) {
            val fromJson = runCatching {
                json.decodeFromString<List<TeamContact>>(trimmed)
            }.getOrNull()
            if (fromJson != null) {
                return fromJson.mapNotNull { item ->
                    val clean10 = normalizeMxPhone10(item.phone10)
                    if (clean10.length == 10) {
                        TeamContact(
                            id = item.id.ifBlank { UUID.randomUUID().toString() },
                            name = item.name.trim().ifBlank { "Contacto ${clean10.takeLast(4)}" },
                            role = item.role.trim().ifBlank { "Lista Web Pad" },
                            phone10 = clean10
                        )
                    } else {
                        null
                    }
                }.distinctBy { it.phone10 }
            }
        }

        val parsed = mutableListOf<TeamContact>()
        val lines = trimmed.lines()
        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue

            val lower = line.lowercase()
            if (lower.contains("telefono") && lower.contains("nombre")) continue

            val parts = when {
                line.contains(";") -> line.split(";")
                line.contains("\t") -> line.split("\t")
                line.contains(",") -> line.split(",")
                else -> listOf(line)
            }.map { it.trim().removeSurrounding("\"") }

            var phone10 = ""
            val nonPhoneParts = mutableListOf<String>()

            for (part in parts) {
                val candidate = normalizeMxPhone10(part)
                if (phone10.isEmpty() && candidate.length == 10 && part.any { it.isDigit() }) {
                    phone10 = candidate
                } else if (part.isNotBlank()) {
                    nonPhoneParts.add(part)
                }
            }

            if (phone10.length != 10) {
                val fallbackDigits = normalizeMxPhone10(line)
                if (fallbackDigits.length == 10) {
                    phone10 = fallbackDigits
                }
            }

            if (phone10.length == 10) {
                val name = nonPhoneParts.getOrNull(0)?.takeIf { it.isNotBlank() }
                    ?: "Contacto ${phone10.takeLast(4)}"
                val role = nonPhoneParts.getOrNull(1)?.takeIf { it.isNotBlank() }
                    ?: "Lista Web Pad"
                parsed.add(
                    TeamContact(
                        id = UUID.randomUUID().toString(),
                        name = name,
                        role = role,
                        phone10 = phone10
                    )
                )
            }
        }

        return parsed.distinctBy { it.phone10 }
    }

    fun normalizeMxPhone10(input: String): String {
        val digits = input.filter { it.isDigit() }
        return when {
            digits.length == 10 -> digits
            digits.length == 12 && digits.startsWith("52") -> digits.substring(2)
            digits.length == 13 && digits.startsWith("521") -> digits.substring(3)
            digits.length > 10 -> digits.takeLast(10)
            else -> ""
        }
    }
}

class BitsajeRepository(context: Context) {

    private val appContext = context.applicationContext
    private val writeMutex = Mutex()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    companion object {
        private val KEY_CONTACTS_JSON = stringPreferencesKey("contacts_json")
        private val KEY_HISTORY_JSON = stringPreferencesKey("history_json")
        private val KEY_PHONE_FORMAT = stringPreferencesKey("phone_format_mode")
        private val KEY_SIM_STRATEGY = stringPreferencesKey("sim_dispatch_strategy")
        private val KEY_INTERVAL_MS = longPreferencesKey("dispatch_interval_ms")
        private const val MAX_HISTORY_BATCHES = 100
    }

    val contactsFlow: Flow<List<TeamContact>> = appContext.bitsajeDataStore.data.map { prefs ->
        decodeContacts(prefs[KEY_CONTACTS_JSON])
    }

    val historyFlow: Flow<List<CampaignHistoryBatch>> = appContext.bitsajeDataStore.data.map { prefs ->
        decodeHistory(prefs[KEY_HISTORY_JSON])
    }

    val phoneFormatModeFlow: Flow<PhoneFormatMode> = appContext.bitsajeDataStore.data.map { prefs ->
        val saved = prefs[KEY_PHONE_FORMAT]
        runCatching {
            if (saved != null) PhoneFormatMode.valueOf(saved) else PhoneFormatMode.NATIONAL_10
        }.getOrDefault(PhoneFormatMode.NATIONAL_10)
    }

    val simStrategyFlow: Flow<SimDispatchStrategy> = appContext.bitsajeDataStore.data.map { prefs ->
        val saved = prefs[KEY_SIM_STRATEGY]
        runCatching {
            if (saved != null) SimDispatchStrategy.valueOf(saved) else SimDispatchStrategy.SINGLE_SIM
        }.getOrDefault(SimDispatchStrategy.SINGLE_SIM)
    }

    val intervalMsFlow: Flow<Long> = appContext.bitsajeDataStore.data.map { prefs ->
        prefs[KEY_INTERVAL_MS] ?: 2_000L
    }

    suspend fun setPhoneFormatMode(mode: PhoneFormatMode) {
        writeMutex.withLock {
            appContext.bitsajeDataStore.edit { prefs ->
                prefs[KEY_PHONE_FORMAT] = mode.name
            }
        }
    }

    suspend fun setSimStrategy(strategy: SimDispatchStrategy) {
        writeMutex.withLock {
            appContext.bitsajeDataStore.edit { prefs ->
                prefs[KEY_SIM_STRATEGY] = strategy.name
            }
        }
    }

    suspend fun setIntervalMs(intervalMs: Long) {
        writeMutex.withLock {
            appContext.bitsajeDataStore.edit { prefs ->
                prefs[KEY_INTERVAL_MS] = intervalMs.coerceIn(1_000L, 10_000L)
            }
        }
    }

    suspend fun upsertContact(contact: TeamContact) {
        writeMutex.withLock {
            appContext.bitsajeDataStore.edit { prefs ->
                val current = decodeContacts(prefs[KEY_CONTACTS_JSON]).toMutableList()
                val existingIndex = current.indexOfFirst { it.id == contact.id }
                if (existingIndex >= 0) {
                    current[existingIndex] = contact
                } else {
                    current.add(contact)
                }
                prefs[KEY_CONTACTS_JSON] = json.encodeToString(current)
            }
        }
    }

    suspend fun mergeImportedContacts(imported: List<TeamContact>, replaceAll: Boolean): Int {
        if (imported.isEmpty()) return 0
        var addedCount = 0
        writeMutex.withLock {
            appContext.bitsajeDataStore.edit { prefs ->
                val base = if (replaceAll) {
                    mutableListOf()
                } else {
                    decodeContacts(prefs[KEY_CONTACTS_JSON]).toMutableList()
                }
                val existingPhones = base.map { it.normalized10Digits() }.toMutableSet()
                for (item in imported) {
                    val clean = item.normalized10Digits()
                    if (clean.length == 10 && clean !in existingPhones) {
                        base.add(item.copy(phone10 = clean))
                        existingPhones.add(clean)
                        addedCount++
                    }
                }
                prefs[KEY_CONTACTS_JSON] = json.encodeToString(base)
            }
        }
        return addedCount
    }

    suspend fun deleteContact(contactId: String) {
        writeMutex.withLock {
            appContext.bitsajeDataStore.edit { prefs ->
                val updated = decodeContacts(prefs[KEY_CONTACTS_JSON]).filterNot { it.id == contactId }
                prefs[KEY_CONTACTS_JSON] = json.encodeToString(updated)
            }
        }
    }

    suspend fun clearAllContacts() {
        writeMutex.withLock {
            appContext.bitsajeDataStore.edit { prefs ->
                prefs[KEY_CONTACTS_JSON] = "[]"
            }
        }
    }

    suspend fun insertHistoryBatch(batch: CampaignHistoryBatch) {
        writeMutex.withLock {
            appContext.bitsajeDataStore.edit { prefs ->
                val current = decodeHistory(prefs[KEY_HISTORY_JSON]).toMutableList()
                current.add(0, batch)
                val trimmed = current.take(MAX_HISTORY_BATCHES)
                prefs[KEY_HISTORY_JSON] = json.encodeToString(trimmed)
            }
        }
    }

    suspend fun updateRecipientStatus(
        batchId: String,
        contactId: String,
        status: DeliveryStatus,
        detail: String,
        simUsedLabel: String? = null
    ) {
        writeMutex.withLock {
            appContext.bitsajeDataStore.edit { prefs ->
                val current = decodeHistory(prefs[KEY_HISTORY_JSON]).toMutableList()
                val batchIndex = current.indexOfFirst { it.id == batchId }
                if (batchIndex >= 0) {
                    val batch = current[batchIndex]
                    val updatedResults = batch.results.map { item ->
                        if (item.contactId == contactId) {
                            item.copy(
                                status = status,
                                statusDetail = detail,
                                simUsedLabel = simUsedLabel ?: item.simUsedLabel,
                                timestampMillis = System.currentTimeMillis()
                            )
                        } else {
                            item
                        }
                    }
                    current[batchIndex] = batch.copy(results = updatedResults)
                    prefs[KEY_HISTORY_JSON] = json.encodeToString(current)
                }
            }
        }
    }

    suspend fun clearHistory() {
        writeMutex.withLock {
            appContext.bitsajeDataStore.edit { prefs ->
                prefs[KEY_HISTORY_JSON] = "[]"
            }
        }
    }

    private fun decodeContacts(raw: String?): List<TeamContact> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<TeamContact>>(raw) }.getOrDefault(emptyList())
    }

    private fun decodeHistory(raw: String?): List<CampaignHistoryBatch> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<CampaignHistoryBatch>>(raw) }.getOrDefault(emptyList())
    }
}
