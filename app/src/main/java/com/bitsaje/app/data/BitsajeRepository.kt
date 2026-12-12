package com.bitsaje.app.data

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.bitsaje.app.model.CampaignHistoryBatch
import com.bitsaje.app.model.DeliveryStatus
import com.bitsaje.app.model.PhoneFormatMode
import com.bitsaje.app.model.QrSyncBundle
import com.bitsaje.app.model.RemoteCampaign
import com.bitsaje.app.model.RemoteCampaignStatus
import com.bitsaje.app.model.SimDispatchStrategy
import com.bitsaje.app.model.TeamContact
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.Inflater

private val Context.bitsajeDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "bitsaje_greyhound_store"
)

object ContactListParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseBulkInput(rawInput: String): List<TeamContact> {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return emptyList()

        if (trimmed.startsWith("[") || trimmed.startsWith("{")) {
            val fromJson = parseJsonContacts(trimmed)
            if (fromJson != null) {
                return fromJson.distinctBy { it.phone10 }
            }
        }

        val parsed = mutableListOf<TeamContact>()
        val lines = trimmed.lines()
        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue

            val lower = line.lowercase()
            if ((lower.contains("telefono") || lower.contains("número") || lower.contains("numero")) && lower.contains("nombre")) {
                continue
            }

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
                val name = nonPhoneParts.firstOrNull()?.takeIf { it.isNotBlank() }
                    ?: "Contacto ${phone10.takeLast(4)}"
                parsed.add(
                    TeamContact(
                        id = UUID.randomUUID().toString(),
                        name = name,
                        phone10 = phone10
                    )
                )
            }
        }

        return parsed.distinctBy { it.phone10 }
    }

    private fun parseJsonContacts(trimmed: String): List<TeamContact>? {
        val element = runCatching { json.parseToJsonElement(trimmed) }.getOrNull() ?: return null
        val array: JsonArray = when (element) {
            is JsonArray -> element
            is JsonObject -> (element["contacts"] as? JsonArray)
                ?: (element["items"] as? JsonArray)
                ?: (element["lista"] as? JsonArray)
                ?: return null
            else -> return null
        }

        return parseJsonArray(array)
    }

    fun parseJsonArray(array: JsonArray): List<TeamContact> {
        return array.mapNotNull { entry ->
            when (entry) {
                is JsonArray -> {
                    val phoneRaw = entry.getOrNull(1)?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
                    val clean10 = normalizeMxPhone10(phoneRaw)
                    if (clean10.length != 10) return@mapNotNull null
                    val rawName = entry.getOrNull(0)?.let { (it as? JsonPrimitive)?.contentOrNull }?.trim().orEmpty()
                    TeamContact(
                        id = UUID.randomUUID().toString(),
                        name = rawName.ifBlank { "Contacto ${clean10.takeLast(4)}" },
                        phone10 = clean10
                    )
                }
                is JsonObject -> {
                    val rawPhone = listOf("phone10", "phone", "telefono", "teléfono", "numero", "número", "celular")
                        .firstNotNullOfOrNull { key -> (entry[key] as? JsonPrimitive)?.contentOrNull }
                        .orEmpty()
                    val clean10 = normalizeMxPhone10(rawPhone)
                    if (clean10.length != 10) return@mapNotNull null

                    val rawName = listOf("name", "nombre", "contacto")
                        .firstNotNullOfOrNull { key -> (entry[key] as? JsonPrimitive)?.contentOrNull?.trim() }
                        .orEmpty()
                    val rawId = (entry["id"] as? JsonPrimitive)?.contentOrNull.orEmpty()

                    TeamContact(
                        id = rawId.ifBlank { UUID.randomUUID().toString() },
                        name = rawName.ifBlank { "Contacto ${clean10.takeLast(4)}" },
                        phone10 = clean10
                    )
                }
                else -> null
            }
        }
    }

    fun parseCampaignPayload(rawInput: String): Pair<List<RemoteCampaign>, List<TeamContact>> {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return emptyList<RemoteCampaign>() to emptyList()
        val element = runCatching { json.parseToJsonElement(trimmed) }.getOrNull()
            ?: return emptyList<RemoteCampaign>() to emptyList()

        val contacts = mutableListOf<TeamContact>()
        val campaigns = mutableListOf<RemoteCampaign>()

        when (element) {
            is JsonArray -> {
                element.forEach { el ->
                    (el as? JsonObject)?.let { parseSingleCampaignObject(it)?.let(campaigns::add) }
                }
            }
            is JsonObject -> {
                val contactsArray = (element["contacts"] as? JsonArray)
                    ?: (element["lista"] as? JsonArray)
                if (contactsArray != null) {
                    contacts.addAll(parseJsonArray(contactsArray))
                }
                val campaignsArray = element["campaigns"] as? JsonArray
                if (campaignsArray != null) {
                    campaignsArray.forEach { el ->
                        (el as? JsonObject)?.let { parseSingleCampaignObject(it)?.let(campaigns::add) }
                    }
                } else {
                    val nested = (element["campaign"] as? JsonObject) ?: element
                    parseSingleCampaignObject(nested)?.let(campaigns::add)
                }
            }
            else -> {}
        }

        return campaigns to contacts.distinctBy { it.phone10 }
    }

    fun parseSingleCampaignObject(obj: JsonObject): RemoteCampaign? {
        val message = listOf("message", "mensaje", "text", "body")
            .firstNotNullOfOrNull { k -> (obj[k] as? JsonPrimitive)?.contentOrNull?.trim() }
            .orEmpty()
        if (message.isBlank()) return null

        val title = listOf("title", "campaignTitle", "titulo", "nombre")
            .firstNotNullOfOrNull { k -> (obj[k] as? JsonPrimitive)?.contentOrNull?.trim() }
            .orEmpty()
            .ifBlank { "Campaña Web Pad" }

        val id = (obj["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString()

        val strategyRaw = (obj["simStrategy"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val strategy = if (strategyRaw.equals("SINGLE_SIM", ignoreCase = true)) {
            SimDispatchStrategy.SINGLE_SIM
        } else {
            SimDispatchStrategy.ROTATING_DUAL_SIM
        }

        val formatRaw = (obj["phoneFormatMode"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val formatMode = if (formatRaw.contains("52") || formatRaw.equals("INTERNATIONAL_52", ignoreCase = true)) {
            PhoneFormatMode.INTERNATIONAL_52
        } else {
            PhoneFormatMode.NATIONAL_10
        }

        val simSlotIndex = (obj["simSlotIndex"] as? JsonPrimitive)?.intOrNull ?: 0
        val intervalMs = ((obj["intervalMs"] as? JsonPrimitive)?.longOrNull ?: 1_500L).coerceIn(1_000L, 10_000L)
        val autoCleanEvery200 = (obj["autoCleanEvery200"] as? JsonPrimitive)?.booleanOrNull ?: true
        val autoStart = (obj["autoStart"] as? JsonPrimitive)?.booleanOrNull ?: false

        return RemoteCampaign(
            id = id,
            title = title.take(60),
            message = message.take(160),
            simStrategy = strategy,
            simSlotIndex = simSlotIndex,
            phoneFormatMode = formatMode,
            intervalMs = intervalMs,
            autoCleanEvery200 = autoCleanEvery200,
            autoStart = autoStart,
            status = if (autoStart) RemoteCampaignStatus.PENDIENTE_ACTIVACION else RemoteCampaignStatus.LISTA
        )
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

object QrSyncDecoder {
    private val json = Json { ignoreUnknownKeys = true }

    fun decodeSyncInput(rawInput: String): QrSyncBundle? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null

        val candidateToken = extractSyncToken(trimmed)
        val decodedJson = if (candidateToken.startsWith("{") || candidateToken.startsWith("[")) {
            candidateToken
        } else {
            decodeTokenBytesToUtf8(candidateToken) ?: return null
        }

        val element = runCatching { json.parseToJsonElement(decodedJson) }.getOrNull() ?: return null
        return when (element) {
            is JsonArray -> {
                val contacts = ContactListParser.parseJsonArray(element).distinctBy { it.phone10 }
                QrSyncBundle(contacts = contacts)
            }
            is JsonObject -> {
                val contactsArray = (element["contacts"] as? JsonArray) ?: JsonArray(emptyList())
                val contacts = ContactListParser.parseJsonArray(contactsArray).distinctBy { it.phone10 }
                val campaign = (element["campaign"] as? JsonObject)?.let {
                    ContactListParser.parseSingleCampaignObject(it)
                }
                val pairingCode = (element["pairingCode"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val remoteHostUrl = (element["remoteHostUrl"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                if (contacts.isEmpty() && campaign == null && pairingCode.isBlank()) {
                    null
                } else {
                    QrSyncBundle(
                        contacts = contacts,
                        campaign = campaign,
                        pairingCode = pairingCode,
                        remoteHostUrl = remoteHostUrl
                    )
                }
            }
            else -> null
        }
    }

    private fun extractSyncToken(raw: String): String {
        if (raw.startsWith("http://", ignoreCase = true) ||
            raw.startsWith("https://", ignoreCase = true) ||
            raw.startsWith("bitsaje://", ignoreCase = true)
        ) {
            val uri = runCatching { Uri.parse(raw) }.getOrNull()
            val param = uri?.getQueryParameter("sync") ?: uri?.getQueryParameter("data")
            if (!param.isNullOrBlank()) return param
        }
        if (raw.contains("sync=")) {
            return raw.substringAfter("sync=").substringBefore("&")
        }
        return raw
    }

    private fun decodeTokenBytesToUtf8(token: String): String? {
        val rawBytes = runCatching {
            Base64.decode(token, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        }.getOrNull() ?: return null
        if (rawBytes.isEmpty()) return null

        val plainBytes = if (rawBytes[0] == 0x78.toByte()) {
            runCatching { inflateZlib(rawBytes) }.getOrNull() ?: rawBytes
        } else {
            rawBytes
        }
        return runCatching { String(plainBytes, Charsets.UTF_8) }.getOrNull()
    }

    private fun inflateZlib(compressed: ByteArray): ByteArray {
        val inflater = Inflater()
        inflater.setInput(compressed)
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        try {
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                if (count == 0) {
                    if (inflater.needsInput()) break
                } else {
                    out.write(buffer, 0, count)
                }
            }
        } finally {
            inflater.end()
        }
        return out.toByteArray()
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
        private val KEY_CAMPAIGNS_JSON = stringPreferencesKey("remote_campaigns_json")
        private val KEY_HISTORY_JSON = stringPreferencesKey("history_json")
        private val KEY_PHONE_FORMAT = stringPreferencesKey("phone_format_mode")
        private val KEY_SIM_STRATEGY = stringPreferencesKey("sim_dispatch_strategy")
        private val KEY_INTERVAL_MS = longPreferencesKey("dispatch_interval_ms")
        private val KEY_AUTO_CLEAN_200 = booleanPreferencesKey("auto_clean_every_200")
        private val KEY_SENT_SINCE_CLEAN = intPreferencesKey("sent_since_last_clean")
        private val KEY_TOTAL_AUTO_CLEANS = intPreferencesKey("total_auto_cleans")
        private val KEY_SIM_ROTATION_CURSOR = intPreferencesKey("sim_rotation_cursor")
        private val KEY_PAIRING_CODE = stringPreferencesKey("pairing_code")
        private val KEY_REMOTE_RELAY_URL = stringPreferencesKey("remote_relay_url")
        private const val MAX_HISTORY_BATCHES = 30
        const val AUTO_CLEAN_THRESHOLD = 200
    }

    val contactsFlow: Flow<List<TeamContact>> = appContext.bitsajeDataStore.data.map { prefs ->
        decodeContacts(prefs[KEY_CONTACTS_JSON])
    }

    val remoteCampaignsFlow: Flow<List<RemoteCampaign>> = appContext.bitsajeDataStore.data.map { prefs ->
        decodeCampaigns(prefs[KEY_CAMPAIGNS_JSON])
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
            if (saved != null) SimDispatchStrategy.valueOf(saved) else SimDispatchStrategy.ROTATING_DUAL_SIM
        }.getOrDefault(SimDispatchStrategy.ROTATING_DUAL_SIM)
    }

    val intervalMsFlow: Flow<Long> = appContext.bitsajeDataStore.data.map { prefs ->
        prefs[KEY_INTERVAL_MS] ?: 1_500L
    }

    val autoCleanEvery200Flow: Flow<Boolean> = appContext.bitsajeDataStore.data.map { prefs ->
        prefs[KEY_AUTO_CLEAN_200] ?: true
    }

    val sentSinceLastCleanFlow: Flow<Int> = appContext.bitsajeDataStore.data.map { prefs ->
        prefs[KEY_SENT_SINCE_CLEAN] ?: 0
    }

    val totalAutoCleansFlow: Flow<Int> = appContext.bitsajeDataStore.data.map { prefs ->
        prefs[KEY_TOTAL_AUTO_CLEANS] ?: 0
    }

    val pairingCodeFlow: Flow<String> = appContext.bitsajeDataStore.data.map { prefs ->
        prefs[KEY_PAIRING_CODE] ?: "BTSJ-8421"
    }

    val remoteRelayUrlFlow: Flow<String> = appContext.bitsajeDataStore.data.map { prefs ->
        prefs[KEY_REMOTE_RELAY_URL] ?: ""
    }

    suspend fun getSimRotationCursor(): Int {
        return appContext.bitsajeDataStore.data.first()[KEY_SIM_ROTATION_CURSOR] ?: 0
    }

    suspend fun setSimRotationCursor(cursor: Int) {
        writeMutex.withLock {
            appContext.bitsajeDataStore.edit { prefs ->
                prefs[KEY_SIM_ROTATION_CURSOR] = cursor
            }
        }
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

    suspend fun setAutoCleanEvery200(enabled: Boolean) {
        writeMutex.withLock {
            appContext.bitsajeDataStore.edit { prefs ->
                prefs[KEY_AUTO_CLEAN_200] = enabled
            }
        }
    }

    suspend fun setRemoteLinkConfig(pairingCode: String, relayUrl: String) {
        writeMutex.withLock {
            appContext.bitsajeDataStore.edit { prefs ->
                val cleanCode = pairingCode.trim().uppercase().ifBlank { "BTSJ-8421" }
                prefs[KEY_PAIRING_CODE] = cleanCode
                prefs[KEY_REMOTE_RELAY_URL] = relayUrl.trim().trimEnd('/')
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

    suspend fun upsertRemoteCampaigns(incoming: List<RemoteCampaign>) {
        if (incoming.isEmpty()) return
        writeMutex.withLock {
            appContext.bitsajeDataStore.edit { prefs ->
                val current = decodeCampaigns(prefs[KEY_CAMPAIGNS_JSON]).toMutableList()
                for (item in incoming) {
                    val idx = current.indexOfFirst { it.id == item.id }
                    if (idx >= 0) {
                        current[idx] = item
                    } else {
                        current.add(0, item)
                    }
                }
                prefs[KEY_CAMPAIGNS_JSON] = json.encodeToString(current.take(25))
            }
        }
    }

    suspend fun updateRemoteCampaignStatus(campaignId: String, status: RemoteCampaignStatus) {
        writeMutex.withLock {
            appContext.bitsajeDataStore.edit { prefs ->
                val current = decodeCampaigns(prefs[KEY_CAMPAIGNS_JSON]).map {
                    if (it.id == campaignId) it.copy(status = status) else it
                }
                prefs[KEY_CAMPAIGNS_JSON] = json.encodeToString(current)
            }
        }
    }

    suspend fun deleteRemoteCampaign(campaignId: String) {
        writeMutex.withLock {
            appContext.bitsajeDataStore.edit { prefs ->
                val updated = decodeCampaigns(prefs[KEY_CAMPAIGNS_JSON]).filterNot { it.id == campaignId }
                prefs[KEY_CAMPAIGNS_JSON] = json.encodeToString(updated)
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

    suspend fun recordSentAndMaybeAutoClean(autoCleanEnabled: Boolean): Pair<Boolean, Pair<Int, Int>> {
        var didClean = false
        var newSentCount = 0
        var newTotalCleans = 0
        writeMutex.withLock {
            appContext.bitsajeDataStore.edit { prefs ->
                val currentCount = (prefs[KEY_SENT_SINCE_CLEAN] ?: 0) + 1
                val currentCleans = prefs[KEY_TOTAL_AUTO_CLEANS] ?: 0
                if (autoCleanEnabled && currentCount >= AUTO_CLEAN_THRESHOLD) {
                    prefs[KEY_SENT_SINCE_CLEAN] = 0
                    prefs[KEY_TOTAL_AUTO_CLEANS] = currentCleans + 1
                    prefs[KEY_HISTORY_JSON] = "[]"
                    didClean = true
                    newSentCount = 0
                    newTotalCleans = currentCleans + 1
                } else {
                    prefs[KEY_SENT_SINCE_CLEAN] = currentCount
                    newSentCount = currentCount
                    newTotalCleans = currentCleans
                }
            }
        }
        return didClean to (newSentCount to newTotalCleans)
    }

    suspend fun purgeMessageRecordsNow(): Int {
        var totalCleans = 0
        writeMutex.withLock {
            appContext.bitsajeDataStore.edit { prefs ->
                totalCleans = (prefs[KEY_TOTAL_AUTO_CLEANS] ?: 0) + 1
                prefs[KEY_SENT_SINCE_CLEAN] = 0
                prefs[KEY_TOTAL_AUTO_CLEANS] = totalCleans
                prefs[KEY_HISTORY_JSON] = "[]"
            }
        }
        return totalCleans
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

    private fun decodeCampaigns(raw: String?): List<RemoteCampaign> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<RemoteCampaign>>(raw) }.getOrDefault(emptyList())
    }

    private fun decodeHistory(raw: String?): List<CampaignHistoryBatch> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<CampaignHistoryBatch>>(raw) }.getOrDefault(emptyList())
    }
}
