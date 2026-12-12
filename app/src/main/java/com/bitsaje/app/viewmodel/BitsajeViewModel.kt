package com.bitsaje.app.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bitsaje.app.data.BitsajeRepository
import com.bitsaje.app.data.ContactListParser
import com.bitsaje.app.data.QrSyncDecoder
import com.bitsaje.app.model.CampaignDispatchProgress
import com.bitsaje.app.model.CampaignHistoryBatch
import com.bitsaje.app.model.PhoneFormatMode
import com.bitsaje.app.model.RemoteCampaign
import com.bitsaje.app.model.RemoteCampaignStatus
import com.bitsaje.app.model.SimDispatchStrategy
import com.bitsaje.app.model.SimSlotOption
import com.bitsaje.app.model.TeamContact
import com.bitsaje.app.sms.SmsEngine
import com.bitsaje.app.webpad.LocalWebPadServer
import com.bitsaje.app.webpad.WebPadControlCallbacks
import com.bitsaje.app.webpad.WebPadServerState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

enum class AppTab {
    CAMPANA,
    WEBPAD,
    HISTORIAL
}

class BitsajeViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = BitsajeRepository(application)
    private val smsEngine = SmsEngine(application, repository)
    private val json = Json { ignoreUnknownKeys = true }

    private val webPadControlCallbacks = object : WebPadControlCallbacks {
        override fun currentProgressSnapshot(): CampaignDispatchProgress = _dispatchProgress.value

        override fun activateCampaignRemotely(
            campaign: RemoteCampaign,
            attachedContacts: List<TeamContact>?
        ): Boolean {
            return launchRemoteCampaignInternal(campaign, attachedContacts)
        }

        override fun activateCampaignByIdRemotely(campaignId: String): Boolean {
            val found = remoteCampaigns.value.firstOrNull { it.id == campaignId } ?: return false
            return launchRemoteCampaignInternal(found, null)
        }

        override fun stopCampaignRemotely() {
            stopMassCampaign()
        }

        override fun triggerManualCleanupRemotely() {
            purgeMessagesNow()
        }
    }

    private val webPadServer = LocalWebPadServer(repository, webPadControlCallbacks)

    val contacts: StateFlow<List<TeamContact>> = repository.contactsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptyList()
    )

    val remoteCampaigns: StateFlow<List<RemoteCampaign>> = repository.remoteCampaignsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptyList()
    )

    val history: StateFlow<List<CampaignHistoryBatch>> = repository.historyFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptyList()
    )

    val phoneFormatMode: StateFlow<PhoneFormatMode> = repository.phoneFormatModeFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = PhoneFormatMode.NATIONAL_10
    )

    val simStrategy: StateFlow<SimDispatchStrategy> = repository.simStrategyFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = SimDispatchStrategy.ROTATING_DUAL_SIM
    )

    val intervalMs: StateFlow<Long> = repository.intervalMsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = 1_500L
    )

    val autoCleanEvery200: StateFlow<Boolean> = repository.autoCleanEvery200Flow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = true
    )

    val sentSinceLastClean: StateFlow<Int> = repository.sentSinceLastCleanFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = 0
    )

    val totalAutoCleans: StateFlow<Int> = repository.totalAutoCleansFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = 0
    )

    val pairingCode: StateFlow<String> = repository.pairingCodeFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = "BTSJ-8421"
    )

    val remoteRelayUrl: StateFlow<String> = repository.remoteRelayUrlFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = ""
    )

    val webPadServerState: StateFlow<WebPadServerState> = webPadServer.state

    private val _selectedContactIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedContactIds: StateFlow<Set<String>> = _selectedContactIds.asStateFlow()

    private val _campaignTitle = MutableStateFlow("Campaña Masiva")
    val campaignTitle: StateFlow<String> = _campaignTitle.asStateFlow()

    private val _messageText = MutableStateFlow("")
    val messageText: StateFlow<String> = _messageText.asStateFlow()

    private val _simSlots = MutableStateFlow<List<SimSlotOption>>(emptyList())
    val simSlots: StateFlow<List<SimSlotOption>> = _simSlots.asStateFlow()

    private val _selectedSimIndex = MutableStateFlow(0)
    val selectedSimIndex: StateFlow<Int> = _selectedSimIndex.asStateFlow()

    private val _dispatchProgress = MutableStateFlow(CampaignDispatchProgress())
    val dispatchProgress: StateFlow<CampaignDispatchProgress> = _dispatchProgress.asStateFlow()

    private val _hasSmsPermission = MutableStateFlow(false)
    val hasSmsPermission: StateFlow<Boolean> = _hasSmsPermission.asStateFlow()

    private val _hasPhoneStatePermission = MutableStateFlow(false)
    val hasPhoneStatePermission: StateFlow<Boolean> = _hasPhoneStatePermission.asStateFlow()

    private val _activeTab = MutableStateFlow(AppTab.CAMPANA)
    val activeTab: StateFlow<AppTab> = _activeTab.asStateFlow()

    private val _importBannerMessage = MutableStateFlow<String?>(null)
    val importBannerMessage: StateFlow<String?> = _importBannerMessage.asStateFlow()

    private val _isCloudRelayActive = MutableStateFlow(false)
    val isCloudRelayActive: StateFlow<Boolean> = _isCloudRelayActive.asStateFlow()

    val selectedContacts: StateFlow<List<TeamContact>> = combine(
        contacts,
        _selectedContactIds
    ) { list, ids ->
        list.filter { it.id in ids }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptyList()
    )

    private val knownContactIds = mutableSetOf<String>()
    private var cloudRelayJob: Job? = null

    init {
        smsEngine.registerReceiver()
        refreshSimSlots()
        webPadServer.start()
        viewModelScope.launch {
            contacts.collect { list ->
                val currentIds = list.map { it.id }.toSet()
                val newIds = currentIds.filter { it !in knownContactIds }
                if (newIds.isNotEmpty()) {
                    knownContactIds.addAll(newIds)
                    _selectedContactIds.value = _selectedContactIds.value + newIds
                }
                knownContactIds.retainAll(currentIds)
                _selectedContactIds.value = _selectedContactIds.value.intersect(currentIds)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        cloudRelayJob?.cancel()
        smsEngine.unregisterReceiver()
        webPadServer.stop()
    }

    fun selectTab(tab: AppTab) {
        _activeTab.value = tab
    }

    fun updatePermissionStates(smsGranted: Boolean, phoneStateGranted: Boolean) {
        _hasSmsPermission.value = smsGranted
        _hasPhoneStatePermission.value = phoneStateGranted
        refreshSimSlots()
    }

    fun refreshSimSlots() {
        val slots = smsEngine.getAvailableSimSlots()
        _simSlots.value = slots
        if (_selectedSimIndex.value >= slots.size) {
            _selectedSimIndex.value = 0
        }
    }

    fun selectSimIndex(index: Int) {
        if (index in _simSlots.value.indices) {
            _selectedSimIndex.value = index
        }
    }

    fun updateCampaignTitle(title: String) {
        _campaignTitle.value = title.take(60)
    }

    fun updateMessageText(newText: String) {
        _messageText.value = newText.take(160)
    }

    fun applyTemplate(template: String) {
        _messageText.value = template.take(160)
    }

    fun setPhoneFormatMode(mode: PhoneFormatMode) {
        viewModelScope.launch {
            repository.setPhoneFormatMode(mode)
        }
    }

    fun setSimStrategy(strategy: SimDispatchStrategy) {
        viewModelScope.launch {
            repository.setSimStrategy(strategy)
        }
    }

    fun setIntervalMs(ms: Long) {
        viewModelScope.launch {
            repository.setIntervalMs(ms)
        }
    }

    fun setAutoCleanEvery200(enabled: Boolean) {
        viewModelScope.launch {
            repository.setAutoCleanEvery200(enabled)
        }
    }

    fun purgeMessagesNow() {
        viewModelScope.launch(Dispatchers.IO) {
            smsEngine.attemptSystemSentPurge()
            val total = repository.purgeMessageRecordsNow()
            _importBannerMessage.value = "Limpieza ejecutada (#$total). Registros y cola liberados."
        }
    }

    fun saveRemoteRelayConfig(code: String, url: String, enablePolling: Boolean) {
        viewModelScope.launch {
            repository.setRemoteLinkConfig(code, url)
            if (enablePolling && url.isNotBlank()) {
                startCloudRelayPolling(code.trim().uppercase().ifBlank { "BTSJ-8421" }, url.trim().trimEnd('/'))
            } else {
                stopCloudRelayPolling()
            }
        }
    }

    fun toggleCloudRelayPolling() {
        if (_isCloudRelayActive.value) {
            stopCloudRelayPolling()
        } else {
            val url = remoteRelayUrl.value.trim().trimEnd('/')
            if (url.isNotBlank()) {
                startCloudRelayPolling(pairingCode.value, url)
            } else {
                _importBannerMessage.value = "Ingresa la URL del Web Pad Remoto para activar el vínculo."
            }
        }
    }

    private fun stopCloudRelayPolling() {
        cloudRelayJob?.cancel()
        cloudRelayJob = null
        _isCloudRelayActive.value = false
    }

    private fun startCloudRelayPolling(code: String, baseUrl: String) {
        cloudRelayJob?.cancel()
        _isCloudRelayActive.value = true
        cloudRelayJob = viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                runCatching {
                    postRemoteTelemetry(code, baseUrl)
                    pollRemoteCommands(code, baseUrl)
                }
                delay(4_000L)
            }
        }
    }

    private suspend fun postRemoteTelemetry(code: String, baseUrl: String) {
        val p = _dispatchProgress.value
        val payload = buildString {
            append("{")
            append(""""pairingCode":${json.encodeToString(code)},""")
            append(""""online":true,""")
            append(""""isSending":${p.isSending},""")
            append(""""activeCampaignTitle":${json.encodeToString(p.currentCampaignTitle)},""")
            append(""""activeSimLabel":${json.encodeToString(p.activeSimLabel)},""")
            append(""""completed":${p.completed},""")
            append(""""total":${p.total},""")
            append(""""sentSinceLastClean":${sentSinceLastClean.value},""")
            append(""""autoCleanThreshold":${BitsajeRepository.AUTO_CLEAN_THRESHOLD},""")
            append(""""totalAutoCleans":${totalAutoCleans.value},""")
            append(""""lastMessage":${json.encodeToString(p.statusNote)}""")
            append("}")
        }
        val conn = (URL("$baseUrl/api/remote/$code/status").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 4_000
            readTimeout = 4_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
        conn.responseCode
        conn.disconnect()
    }

    private suspend fun pollRemoteCommands(code: String, baseUrl: String) {
        val conn = (URL("$baseUrl/api/remote/$code/poll").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 4_000
            readTimeout = 4_000
        }
        if (conn.responseCode == 200) {
            val raw = conn.inputStream.bufferedReader().use { it.readText() }
            val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            if (obj != null) {
                val command = (obj["command"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val contactsArr = obj["contacts"] as? JsonArray
                val importedContacts = contactsArr?.let { ContactListParser.parseJsonArray(it).distinctBy { c -> c.phone10 } }.orEmpty()
                if (importedContacts.isNotEmpty()) {
                    repository.mergeImportedContacts(importedContacts, replaceAll = false)
                }
                val campaignObj = obj["campaign"] as? JsonObject
                val parsedCampaign = campaignObj?.let { ContactListParser.parseSingleCampaignObject(it) }
                if (parsedCampaign != null) {
                    repository.upsertRemoteCampaigns(listOf(parsedCampaign))
                }
                when (command.uppercase()) {
                    "ACTIVATE" -> {
                        if (parsedCampaign != null) {
                            launchRemoteCampaignInternal(parsedCampaign, importedContacts.takeIf { it.isNotEmpty() })
                        }
                    }
                    "STOP" -> stopMassCampaign()
                    "CLEANUP" -> purgeMessagesNow()
                }
            }
        }
        conn.disconnect()
    }

    fun toggleWebPadServer() {
        if (webPadServer.state.value.isRunning) {
            webPadServer.stop()
        } else {
            webPadServer.start()
        }
    }

    fun dismissImportBanner() {
        _importBannerMessage.value = null
    }

    fun importBulkContacts(rawText: String, replaceAll: Boolean) {
        val trimmed = rawText.trim()
        if (trimmed.contains("sync=") || trimmed.startsWith("bitsaje://", ignoreCase = true) || trimmed.startsWith("http", ignoreCase = true)) {
            if (importQrOrSyncLink(trimmed)) return
        }
        val parsed = ContactListParser.parseBulkInput(rawText)
        if (parsed.isEmpty()) {
            _importBannerMessage.value = "No se detectaron números válidos a 10 dígitos."
            return
        }
        viewModelScope.launch {
            val added = repository.mergeImportedContacts(parsed, replaceAll = replaceAll)
            val newIds = parsed.map { it.id }.toSet()
            _selectedContactIds.value = if (replaceAll) {
                newIds
            } else {
                _selectedContactIds.value + newIds
            }
            _importBannerMessage.value = "Lista cargada: $added contacto(s) agregados."
        }
    }

    fun importQrOrSyncLink(rawQrOrUrl: String): Boolean {
        val bundle = QrSyncDecoder.decodeSyncInput(rawQrOrUrl) ?: return false
        viewModelScope.launch {
            var summaryParts = mutableListOf<String>()
            if (bundle.contacts.isNotEmpty()) {
                val added = repository.mergeImportedContacts(bundle.contacts, replaceAll = false)
                summaryParts.add("${bundle.contacts.size} contactos QR ($added nuevos)")
            }
            if (bundle.pairingCode.isNotBlank() || bundle.remoteHostUrl.isNotBlank()) {
                val targetUrl = bundle.remoteHostUrl.ifBlank { remoteRelayUrl.value }
                val targetCode = bundle.pairingCode.ifBlank { pairingCode.value }
                repository.setRemoteLinkConfig(targetCode, targetUrl)
                if (targetUrl.isNotBlank()) {
                    startCloudRelayPolling(targetCode, targetUrl)
                }
                summaryParts.add("vínculo $targetCode")
            }
            val camp = bundle.campaign
            if (camp != null) {
                repository.upsertRemoteCampaigns(listOf(camp))
                _campaignTitle.value = camp.title
                _messageText.value = camp.message
                repository.setSimStrategy(camp.simStrategy)
                repository.setPhoneFormatMode(camp.phoneFormatMode)
                repository.setIntervalMs(camp.intervalMs)
                repository.setAutoCleanEvery200(camp.autoCleanEvery200)
                summaryParts.add("campaña '${camp.title}'")

                if (camp.autoStart && smsEngine.hasSendSmsPermission()) {
                    val targets = bundle.contacts.ifEmpty { contacts.value }
                    launchCampaignWithTargets(camp, targets)
                }
            }
            _importBannerMessage.value = if (summaryParts.isEmpty()) {
                "QR sincronizado con Bitsaje."
            } else {
                "QR sincronizado: ${summaryParts.joinToString(" · ")}"
            }
        }
        return true
    }

    fun loadCampaignIntoComposer(campaign: RemoteCampaign) {
        _campaignTitle.value = campaign.title
        _messageText.value = campaign.message
        setSimStrategy(campaign.simStrategy)
        setPhoneFormatMode(campaign.phoneFormatMode)
        setIntervalMs(campaign.intervalMs)
        setAutoCleanEvery200(campaign.autoCleanEvery200)
        _activeTab.value = AppTab.CAMPANA
    }

    fun activateRemoteCampaign(campaign: RemoteCampaign) {
        launchRemoteCampaignInternal(campaign, null)
    }

    fun deleteRemoteCampaign(campaignId: String) {
        viewModelScope.launch {
            repository.deleteRemoteCampaign(campaignId)
        }
    }

    private fun launchRemoteCampaignInternal(
        campaign: RemoteCampaign,
        attachedContacts: List<TeamContact>?
    ): Boolean {
        if (!smsEngine.hasSendSmsPermission() || _dispatchProgress.value.isSending) {
            viewModelScope.launch {
                repository.upsertRemoteCampaigns(
                    listOf(campaign.copy(status = RemoteCampaignStatus.PENDIENTE_ACTIVACION))
                )
                _importBannerMessage.value = if (!smsEngine.hasSendSmsPermission()) {
                    "Campaña '${campaign.title}' recibida. Autoriza SEND_SMS para activarla."
                } else {
                    "Hay una campaña en curso; '${campaign.title}' quedó en Web Pad."
                }
            }
            return false
        }
        viewModelScope.launch {
            val targets = attachedContacts?.takeIf { it.isNotEmpty() }
                ?: contacts.value.filter { it.id in _selectedContactIds.value }.ifEmpty { contacts.value }
            if (targets.isEmpty()) {
                _importBannerMessage.value = "Campaña '${campaign.title}' recibida sin destinatarios."
                return@launch
            }
            launchCampaignWithTargets(campaign, targets)
        }
        return true
    }

    private fun launchCampaignWithTargets(campaign: RemoteCampaign, targets: List<TeamContact>) {
        viewModelScope.launch {
            _campaignTitle.value = campaign.title
            _messageText.value = campaign.message
            repository.updateRemoteCampaignStatus(campaign.id, RemoteCampaignStatus.ENVIANDO)
            smsEngine.sendMassCampaign(
                campaignTitle = campaign.title,
                messageTemplate = campaign.message,
                recipients = targets,
                availableSims = _simSlots.value,
                selectedSimIndex = campaign.simSlotIndex.coerceIn(0, (_simSlots.value.size - 1).coerceAtLeast(0)),
                simStrategy = campaign.simStrategy,
                phoneFormatMode = campaign.phoneFormatMode,
                intervalMillis = campaign.intervalMs,
                autoCleanEvery200 = campaign.autoCleanEvery200,
                onProgress = { progress ->
                    _dispatchProgress.value = progress
                }
            )
            repository.updateRemoteCampaignStatus(campaign.id, RemoteCampaignStatus.COMPLETADA)
        }
    }

    fun toggleContactSelection(contactId: String) {
        val current = _selectedContactIds.value.toMutableSet()
        if (contactId in current) {
            current.remove(contactId)
        } else {
            current.add(contactId)
        }
        _selectedContactIds.value = current
    }

    fun toggleSelectAll(selectAll: Boolean) {
        _selectedContactIds.value = if (selectAll) {
            contacts.value.map { it.id }.toSet()
        } else {
            emptySet()
        }
    }

    fun saveContact(existingId: String?, name: String, phone10: String) {
        val cleanPhone = phone10.filter { it.isDigit() }.takeLast(10)
        if (name.isBlank() || cleanPhone.length != 10) return

        val contact = TeamContact(
            id = existingId ?: UUID.randomUUID().toString(),
            name = name.trim(),
            phone10 = cleanPhone
        )
        viewModelScope.launch {
            repository.upsertContact(contact)
            if (existingId == null) {
                _selectedContactIds.value = _selectedContactIds.value + contact.id
            }
        }
    }

    fun deleteContact(contactId: String) {
        viewModelScope.launch {
            repository.deleteContact(contactId)
            _selectedContactIds.value = _selectedContactIds.value - contactId
        }
    }

    fun clearAllContacts() {
        viewModelScope.launch {
            repository.clearAllContacts()
            _selectedContactIds.value = emptySet()
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            repository.clearHistory()
        }
    }

    fun startMassCampaign(onCompleted: () -> Unit) {
        val targets = contacts.value.filter { it.id in _selectedContactIds.value }
        val text = _messageText.value.trim()
        if (targets.isEmpty() || text.isEmpty() || _dispatchProgress.value.isSending) return

        viewModelScope.launch {
            smsEngine.sendMassCampaign(
                campaignTitle = _campaignTitle.value.trim(),
                messageTemplate = text,
                recipients = targets,
                availableSims = _simSlots.value,
                selectedSimIndex = _selectedSimIndex.value,
                simStrategy = simStrategy.value,
                phoneFormatMode = phoneFormatMode.value,
                intervalMillis = intervalMs.value,
                autoCleanEvery200 = autoCleanEvery200.value,
                onProgress = { progress ->
                    _dispatchProgress.value = progress
                }
            )
            onCompleted()
        }
    }

    fun stopMassCampaign() {
        smsEngine.cancelCampaign()
    }
}
