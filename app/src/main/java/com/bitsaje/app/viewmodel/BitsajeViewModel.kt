package com.bitsaje.app.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bitsaje.app.data.BitsajeRepository
import com.bitsaje.app.data.ContactListParser
import com.bitsaje.app.model.CampaignDispatchProgress
import com.bitsaje.app.model.CampaignHistoryBatch
import com.bitsaje.app.model.PhoneFormatMode
import com.bitsaje.app.model.SimDispatchStrategy
import com.bitsaje.app.model.SimSlotOption
import com.bitsaje.app.model.TeamContact
import com.bitsaje.app.sms.SmsEngine
import com.bitsaje.app.webpad.LocalWebPadServer
import com.bitsaje.app.webpad.WebPadServerState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

enum class AppTab {
    CAMPANA,
    WEBPAD,
    HISTORIAL
}

class BitsajeViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = BitsajeRepository(application)
    private val smsEngine = SmsEngine(application, repository)
    private val webPadServer = LocalWebPadServer(repository)

    val contacts: StateFlow<List<TeamContact>> = repository.contactsFlow.stateIn(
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
        initialValue = SimDispatchStrategy.SINGLE_SIM
    )

    val intervalMs: StateFlow<Long> = repository.intervalMsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = 2_000L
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

    init {
        smsEngine.registerReceiver()
        refreshSimSlots()
        webPadServer.start()
    }

    override fun onCleared() {
        super.onCleared()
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

    fun saveContact(existingId: String?, name: String, role: String, phone10: String) {
        val cleanPhone = phone10.filter { it.isDigit() }.takeLast(10)
        if (name.isBlank() || cleanPhone.length != 10) return

        val contact = TeamContact(
            id = existingId ?: UUID.randomUUID().toString(),
            name = name.trim(),
            role = role.trim().ifBlank { "Campaña" },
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
