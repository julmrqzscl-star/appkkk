package com.bitsaje.app.sms

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat
import com.bitsaje.app.data.BitsajeRepository
import com.bitsaje.app.model.CampaignDispatchProgress
import com.bitsaje.app.model.CampaignHistoryBatch
import com.bitsaje.app.model.DeliveryStatus
import com.bitsaje.app.model.PhoneFormatMode
import com.bitsaje.app.model.RecipientResult
import com.bitsaje.app.model.SimDispatchStrategy
import com.bitsaje.app.model.SimSlotOption
import com.bitsaje.app.model.TeamContact
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class SmsEngine(
    context: Context,
    private val repository: BitsajeRepository
) {
    private val appContext = context.applicationContext
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requestCodeCounter = AtomicInteger(2000)
    private val cancelRequested = AtomicBoolean(false)
    private val pendingAcks = ConcurrentHashMap<String, CompletableDeferred<Pair<DeliveryStatus, String>>>()
    private var isReceiverRegistered = false

    companion object {
        const val ACTION_SMS_SENT = "com.bitsaje.app.ACTION_SMS_SENT"
        private const val EXTRA_BATCH_ID = "extra_batch_id"
        private const val EXTRA_CONTACT_ID = "extra_contact_id"
        private const val EXTRA_SIM_LABEL = "extra_sim_label"
        private const val EXTRA_ACK_KEY = "extra_ack_key"
        private const val SYNCHRONOUS_ACK_TIMEOUT_MS = 12_000L
    }

    private val sentBroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_SMS_SENT) return
            val batchId = intent.getStringExtra(EXTRA_BATCH_ID) ?: return
            val contactId = intent.getStringExtra(EXTRA_CONTACT_ID) ?: return
            val simLabel = intent.getStringExtra(EXTRA_SIM_LABEL)
            val ackKey = intent.getStringExtra(EXTRA_ACK_KEY)

            val errorCodeExtra = if (intent.hasExtra("errorCode")) {
                intent.getIntExtra("errorCode", -1)
            } else {
                -1
            }

            val (status, detail) = mapSmsResult(resultCode, errorCodeExtra)
            ackKey?.let { pendingAcks.remove(it)?.complete(status to detail) }

            val pendingResult = goAsync()
            engineScope.launch {
                try {
                    repository.updateRecipientStatus(
                        batchId = batchId,
                        contactId = contactId,
                        status = status,
                        detail = detail,
                        simUsedLabel = simLabel
                    )
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }

    fun registerReceiver() {
        if (isReceiverRegistered) return
        val filter = IntentFilter(ACTION_SMS_SENT)
        ContextCompat.registerReceiver(
            appContext,
            sentBroadcastReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
        isReceiverRegistered = true
    }

    fun unregisterReceiver() {
        if (!isReceiverRegistered) return
        pendingAcks.values.forEach { it.cancel() }
        pendingAcks.clear()
        runCatching {
            appContext.unregisterReceiver(sentBroadcastReceiver)
        }
        isReceiverRegistered = false
    }

    fun hasSendSmsPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.SEND_SMS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun cancelCampaign() {
        cancelRequested.set(true)
    }

    fun getAvailableSimSlots(): List<SimSlotOption> {
        val defaultOption = SimSlotOption(
            subscriptionId = SubscriptionManager.INVALID_SUBSCRIPTION_ID,
            slotIndex = -1,
            displayName = "SIM predeterminada del teléfono",
            carrierName = "Predeterminada"
        )

        val hasPhoneStatePermission = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasPhoneStatePermission) {
            return listOf(defaultOption)
        }

        val subscriptionManager = appContext.getSystemService(SubscriptionManager::class.java)
            ?: return listOf(defaultOption)

        val activeList = runCatching {
            @Suppress("MissingPermission")
            subscriptionManager.activeSubscriptionInfoList
        }.getOrNull().orEmpty()

        if (activeList.isEmpty()) {
            return listOf(defaultOption)
        }

        return activeList.sortedBy { it.simSlotIndex }.map { info ->
            val carrier = info.carrierName?.toString()?.takeIf { it.isNotBlank() } ?: "Operador"
            val name = info.displayName?.toString()?.takeIf { it.isNotBlank() } ?: carrier
            SimSlotOption(
                subscriptionId = info.subscriptionId,
                slotIndex = info.simSlotIndex,
                displayName = name,
                carrierName = carrier
            )
        }
    }

    suspend fun sendMassCampaign(
        campaignTitle: String,
        messageTemplate: String,
        recipients: List<TeamContact>,
        availableSims: List<SimSlotOption>,
        selectedSimIndex: Int,
        simStrategy: SimDispatchStrategy,
        phoneFormatMode: PhoneFormatMode,
        intervalMillis: Long,
        autoCleanEvery200: Boolean = true,
        onProgress: (CampaignDispatchProgress) -> Unit
    ) {
        if (recipients.isEmpty() || messageTemplate.isBlank()) return

        registerReceiver()
        cancelRequested.set(false)

        val usableSims = availableSims.ifEmpty {
            listOf(
                SimSlotOption(
                    subscriptionId = SubscriptionManager.INVALID_SUBSCRIPTION_ID,
                    slotIndex = -1,
                    displayName = "SIM predeterminada",
                    carrierName = "Predeterminada"
                )
            )
        }

        val isRotating = simStrategy == SimDispatchStrategy.ROTATING_DUAL_SIM && usableSims.size >= 2
        val singleSim = usableSims.getOrElse(selectedSimIndex) { usableSims.first() }
        val startCursor = if (isRotating) repository.getSimRotationCursor() % usableSims.size else 0

        val strategyLabel = if (isRotating) {
            "Rotación Dual SIM (${usableSims.joinToString(" ↔ ") { "SIM ${it.slotIndex + 1}" }})"
        } else {
            singleSim.label()
        }

        val effectiveTitle = campaignTitle.ifBlank { "Campaña Masiva" }
        val batchId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val formatLabel = if (phoneFormatMode == PhoneFormatMode.NATIONAL_10) {
            "10 dígitos"
        } else {
            "+52"
        }

        val initialResults = recipients.mapIndexed { index, contact ->
            val assignedSim = if (isRotating) usableSims[(startCursor + index) % usableSims.size] else singleSim
            RecipientResult(
                contactId = contact.id,
                contactName = contact.name,
                phoneNumber = contact.toDialString(phoneFormatMode),
                simUsedLabel = assignedSim.label(),
                status = DeliveryStatus.SENDING,
                statusDetail = "En cola (${assignedSim.label()})...",
                timestampMillis = now
            )
        }

        repository.insertHistoryBatch(
            CampaignHistoryBatch(
                id = batchId,
                campaignTitle = effectiveTitle,
                message = messageTemplate,
                createdAtMillis = now,
                simStrategyLabel = strategyLabel,
                dialFormatLabel = formatLabel,
                results = initialResults
            )
        )

        if (!hasSendSmsPermission()) {
            recipients.forEach { contact ->
                repository.updateRecipientStatus(
                    batchId = batchId,
                    contactId = contact.id,
                    status = DeliveryStatus.ERROR,
                    detail = "SecurityException: Permiso SEND_SMS denegado o bloqueado en Ajustes restringidos"
                )
            }
            onProgress(CampaignDispatchProgress(isSending = false))
            return
        }

        var simCursor = startCursor
        var sentSuccessCount = 0

        for ((index, contact) in recipients.withIndex()) {
            if (cancelRequested.get()) {
                for (remainingIndex in index until recipients.size) {
                    val skipped = recipients[remainingIndex]
                    repository.updateRecipientStatus(
                        batchId = batchId,
                        contactId = skipped.id,
                        status = DeliveryStatus.ERROR,
                        detail = "Campaña detenida manualmente por el usuario"
                    )
                }
                break
            }

            var assignedSim = if (isRotating) usableSims[simCursor % usableSims.size] else singleSim
            val personalizedText = personalizeMessage(messageTemplate, contact)

            onProgress(
                CampaignDispatchProgress(
                    isSending = true,
                    total = recipients.size,
                    completed = index,
                    sentCount = sentSuccessCount,
                    currentRecipientName = contact.name,
                    activeSimLabel = assignedSim.label(),
                    currentCampaignTitle = effectiveTitle,
                    isWaitingInterval = false,
                    statusNote = "Despacho síncrono ${index + 1}/${recipients.size}"
                )
            )

            // Envío estrictamente síncrono: espera confirmación BroadcastReceiver (o timeout seguro) antes de pasar al siguiente SMS
            var outcome = dispatchSingleSmsSynchronous(
                batchId = batchId,
                contact = contact,
                destination = contact.toDialString(phoneFormatMode),
                message = personalizedText,
                assignedSim = assignedSim
            )

            // Si está en Rotación Dual SIM y la SIM actual reporta error de límite/sin señal, cambia a la otra SIM y reintenta
            if (isRotating && outcome.first == DeliveryStatus.ERROR &&
                (outcome.second.contains("LIMIT_EXCEEDED") || outcome.second.contains("NO_SERVICE") || outcome.second.contains("RADIO_OFF"))
            ) {
                simCursor = (simCursor + 1) % usableSims.size
                assignedSim = usableSims[simCursor]
                outcome = dispatchSingleSmsSynchronous(
                    batchId = batchId,
                    contact = contact,
                    destination = contact.toDialString(phoneFormatMode),
                    message = personalizedText,
                    assignedSim = assignedSim
                )
            }

            if (outcome.first == DeliveryStatus.SENT) {
                sentSuccessCount++
            }

            if (isRotating) {
                simCursor = (simCursor + 1) % usableSims.size
                repository.setSimRotationCursor(simCursor)
            }

            // Conteo para auto-limpieza cada 200 mensajes (evita colapsos y mantiene sincronía)
            val (didClean, cleanTuple) = repository.recordSentAndMaybeAutoClean(autoCleanEvery200)
            val (sentSinceClean, totalAutoCleans) = cleanTuple

            val note = if (didClean) {
                attemptSystemSentPurge()
                "Limpieza automática cada 200 SMS ejecutada (#$totalAutoCleans)"
            } else {
                ""
            }

            val completedCount = index + 1
            val hasNext = index < recipients.lastIndex && !cancelRequested.get()
            onProgress(
                CampaignDispatchProgress(
                    isSending = true,
                    total = recipients.size,
                    completed = completedCount,
                    sentCount = sentSuccessCount,
                    currentRecipientName = contact.name,
                    activeSimLabel = assignedSim.label(),
                    currentCampaignTitle = effectiveTitle,
                    isWaitingInterval = hasNext,
                    sentSinceLastClean = sentSinceClean,
                    autoCleanThreshold = BitsajeRepository.AUTO_CLEAN_THRESHOLD,
                    totalAutoCleans = totalAutoCleans,
                    statusNote = note
                )
            )

            if (didClean && hasNext) {
                delay(650L)
            }

            if (hasNext) {
                delay(intervalMillis.coerceIn(1_000L, 10_000L))
            }
        }

        onProgress(CampaignDispatchProgress(isSending = false))
    }

    fun attemptSystemSentPurge(): Boolean {
        return runCatching {
            val rowsDeleted = appContext.contentResolver.delete(
                Telephony.Sms.Sent.CONTENT_URI,
                null,
                null
            )
            rowsDeleted >= 0
        }.getOrDefault(false)
    }

    private fun personalizeMessage(template: String, contact: TeamContact): String {
        return template
            .replace("{nombre}", contact.name, ignoreCase = true)
            .take(160)
    }

    private suspend fun dispatchSingleSmsSynchronous(
        batchId: String,
        contact: TeamContact,
        destination: String,
        message: String,
        assignedSim: SimSlotOption
    ): Pair<DeliveryStatus, String> {
        val smsManager = try {
            resolveSmsManager(assignedSim.subscriptionId)
        } catch (se: SecurityException) {
            val msg = "SecurityException (${assignedSim.label()}): ${se.localizedMessage ?: "sin detalle"}"
            repository.updateRecipientStatus(
                batchId = batchId,
                contactId = contact.id,
                status = DeliveryStatus.ERROR,
                detail = msg,
                simUsedLabel = assignedSim.label()
            )
            return DeliveryStatus.ERROR to msg
        } catch (e: Exception) {
            val msg = "Error SmsManager (${assignedSim.label()}): ${e.localizedMessage ?: e.javaClass.simpleName}"
            repository.updateRecipientStatus(
                batchId = batchId,
                contactId = contact.id,
                status = DeliveryStatus.ERROR,
                detail = msg,
                simUsedLabel = assignedSim.label()
            )
            return DeliveryStatus.ERROR to msg
        }

        val ackKey = "$batchId:${contact.id}:${requestCodeCounter.get()}"
        val ackDeferred = CompletableDeferred<Pair<DeliveryStatus, String>>()
        pendingAcks[ackKey] = ackDeferred

        val sentPendingIntent = createSentPendingIntent(
            batchId = batchId,
            contactId = contact.id,
            simLabel = assignedSim.label(),
            ackKey = ackKey
        )

        try {
            val parts = smsManager.divideMessage(message)
            if (parts.size <= 1) {
                smsManager.sendTextMessage(
                    destination,
                    null,
                    message,
                    sentPendingIntent,
                    null
                )
            } else {
                val sentIntents = ArrayList<PendingIntent?>(parts.size)
                repeat(parts.size - 1) { sentIntents.add(null) }
                sentIntents.add(sentPendingIntent)
                smsManager.sendMultipartTextMessage(
                    destination,
                    null,
                    parts,
                    sentIntents,
                    null
                )
            }
        } catch (se: SecurityException) {
            pendingAcks.remove(ackKey)
            val msg = "SecurityException (${assignedSim.label()}): ${se.localizedMessage ?: "Permiso SEND_SMS rechazado"}"
            repository.updateRecipientStatus(
                batchId = batchId,
                contactId = contact.id,
                status = DeliveryStatus.ERROR,
                detail = msg,
                simUsedLabel = assignedSim.label()
            )
            return DeliveryStatus.ERROR to msg
        } catch (e: Exception) {
            pendingAcks.remove(ackKey)
            val msg = "Error al enviar (${e.javaClass.simpleName}): ${e.localizedMessage ?: "desconocido"}"
            repository.updateRecipientStatus(
                batchId = batchId,
                contactId = contact.id,
                status = DeliveryStatus.ERROR,
                detail = msg,
                simUsedLabel = assignedSim.label()
            )
            return DeliveryStatus.ERROR to msg
        }

        val ackOutcome = withTimeoutOrNull(SYNCHRONOUS_ACK_TIMEOUT_MS) {
            ackDeferred.await()
        }
        pendingAcks.remove(ackKey)

        if (ackOutcome != null) {
            return ackOutcome
        }

        val timeoutMsg = "Confirmación pendiente de red (enviado síncronamente)"
        repository.updateRecipientStatus(
            batchId = batchId,
            contactId = contact.id,
            status = DeliveryStatus.SENT,
            detail = timeoutMsg,
            simUsedLabel = assignedSim.label()
        )
        return DeliveryStatus.SENT to timeoutMsg
    }

    private fun createSentPendingIntent(
        batchId: String,
        contactId: String,
        simLabel: String,
        ackKey: String
    ): PendingIntent {
        val requestCode = requestCodeCounter.incrementAndGet()
        val sentIntent = Intent(ACTION_SMS_SENT).apply {
            setPackage(appContext.packageName)
            putExtra(EXTRA_BATCH_ID, batchId)
            putExtra(EXTRA_CONTACT_ID, contactId)
            putExtra(EXTRA_SIM_LABEL, simLabel)
            putExtra(EXTRA_ACK_KEY, ackKey)
        }

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        return try {
            PendingIntent.getBroadcast(appContext, requestCode, sentIntent, flags)
        } catch (_: IllegalArgumentException) {
            PendingIntent.getBroadcast(
                appContext,
                requestCode,
                sentIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        }
    }

    private fun resolveSmsManager(subscriptionId: Int): SmsManager {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val baseManager = appContext.getSystemService(SmsManager::class.java)
                ?: @Suppress("DEPRECATION") SmsManager.getDefault()
            if (subscriptionId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                baseManager.createForSubscriptionId(subscriptionId)
            } else {
                baseManager
            }
        } else {
            @Suppress("DEPRECATION")
            if (subscriptionId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
            } else {
                SmsManager.getDefault()
            }
        }
    }

    private fun mapSmsResult(resultCode: Int, errorCodeExtra: Int): Pair<DeliveryStatus, String> {
        val extraSuffix = if (errorCodeExtra >= 0) " [errorCode=$errorCodeExtra]" else ""
        return when (resultCode) {
            Activity.RESULT_OK -> DeliveryStatus.SENT to "Enviado por red celular (Sent)"
            SmsManager.RESULT_ERROR_GENERIC_FAILURE ->
                DeliveryStatus.ERROR to "Error RESULT_ERROR_GENERIC_FAILURE (código $resultCode$extraSuffix)"
            SmsManager.RESULT_ERROR_NO_SERVICE ->
                DeliveryStatus.ERROR to "Error RESULT_ERROR_NO_SERVICE: Sin señal celular (código $resultCode)"
            SmsManager.RESULT_ERROR_NULL_PDU ->
                DeliveryStatus.ERROR to "Error RESULT_ERROR_NULL_PDU (código $resultCode)"
            SmsManager.RESULT_ERROR_RADIO_OFF ->
                DeliveryStatus.ERROR to "Error RESULT_ERROR_RADIO_OFF: Antena apagada o modo avión (código $resultCode)"
            SmsManager.RESULT_ERROR_LIMIT_EXCEEDED ->
                DeliveryStatus.ERROR to "Error RESULT_ERROR_LIMIT_EXCEEDED: Límite SMS excedido (código $resultCode)"
            SmsManager.RESULT_ERROR_SHORT_CODE_NOT_ALLOWED ->
                DeliveryStatus.ERROR to "Error RESULT_ERROR_SHORT_CODE_NOT_ALLOWED (código $resultCode)"
            SmsManager.RESULT_ERROR_SHORT_CODE_NEVER_ALLOWED ->
                DeliveryStatus.ERROR to "Error RESULT_ERROR_SHORT_CODE_NEVER_ALLOWED (código $resultCode)"
            else ->
                DeliveryStatus.ERROR to "Error de envío (código $resultCode$extraSuffix)"
        }
    }
}
