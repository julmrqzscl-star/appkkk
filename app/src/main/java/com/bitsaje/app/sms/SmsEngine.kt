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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID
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
    private var isReceiverRegistered = false

    companion object {
        const val ACTION_SMS_SENT = "com.bitsaje.app.ACTION_SMS_SENT"
        private const val EXTRA_BATCH_ID = "extra_batch_id"
        private const val EXTRA_CONTACT_ID = "extra_contact_id"
        private const val EXTRA_SIM_LABEL = "extra_sim_label"
    }

    private val sentBroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_SMS_SENT) return
            val batchId = intent.getStringExtra(EXTRA_BATCH_ID) ?: return
            val contactId = intent.getStringExtra(EXTRA_CONTACT_ID) ?: return
            val simLabel = intent.getStringExtra(EXTRA_SIM_LABEL)

            val errorCodeExtra = if (intent.hasExtra("errorCode")) {
                intent.getIntExtra("errorCode", -1)
            } else {
                -1
            }

            val (status, detail) = mapSmsResult(resultCode, errorCodeExtra)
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
        val strategyLabel = if (isRotating) {
            "Rotación Dual SIM (${usableSims.joinToString(" ↔ ") { "SIM ${it.slotIndex + 1}" }})"
        } else {
            singleSim.label()
        }

        val batchId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val formatLabel = if (phoneFormatMode == PhoneFormatMode.NATIONAL_10) {
            "10 dígitos"
        } else {
            "+52"
        }

        val initialResults = recipients.mapIndexed { index, contact ->
            val assignedSim = if (isRotating) usableSims[index % usableSims.size] else singleSim
            RecipientResult(
                contactId = contact.id,
                contactName = contact.name,
                contactRole = contact.role,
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
                campaignTitle = campaignTitle.ifBlank { "Campaña Masiva" },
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

            val assignedSim = if (isRotating) usableSims[index % usableSims.size] else singleSim
            val personalizedText = personalizeMessage(messageTemplate, contact)

            onProgress(
                CampaignDispatchProgress(
                    isSending = true,
                    total = recipients.size,
                    completed = index,
                    sentCount = index,
                    currentRecipientName = contact.name,
                    activeSimLabel = assignedSim.label(),
                    isWaitingInterval = false
                )
            )

            dispatchSingleSms(
                batchId = batchId,
                contact = contact,
                destination = contact.toDialString(phoneFormatMode),
                message = personalizedText,
                assignedSim = assignedSim
            )

            val completedCount = index + 1
            val hasNext = index < recipients.lastIndex && !cancelRequested.get()
            onProgress(
                CampaignDispatchProgress(
                    isSending = true,
                    total = recipients.size,
                    completed = completedCount,
                    sentCount = completedCount,
                    currentRecipientName = contact.name,
                    activeSimLabel = assignedSim.label(),
                    isWaitingInterval = hasNext
                )
            )

            if (hasNext) {
                delay(intervalMillis.coerceIn(1_000L, 10_000L))
            }
        }

        onProgress(CampaignDispatchProgress(isSending = false))
    }

    private fun personalizeMessage(template: String, contact: TeamContact): String {
        return template
            .replace("{nombre}", contact.name, ignoreCase = true)
            .replace("{rol}", contact.role, ignoreCase = true)
            .take(160)
    }

    private suspend fun dispatchSingleSms(
        batchId: String,
        contact: TeamContact,
        destination: String,
        message: String,
        assignedSim: SimSlotOption
    ) {
        val smsManager = try {
            resolveSmsManager(assignedSim.subscriptionId)
        } catch (se: SecurityException) {
            repository.updateRecipientStatus(
                batchId = batchId,
                contactId = contact.id,
                status = DeliveryStatus.ERROR,
                detail = "SecurityException (${assignedSim.label()}): ${se.localizedMessage ?: "sin detalle"}",
                simUsedLabel = assignedSim.label()
            )
            return
        } catch (e: Exception) {
            repository.updateRecipientStatus(
                batchId = batchId,
                contactId = contact.id,
                status = DeliveryStatus.ERROR,
                detail = "Error SmsManager (${assignedSim.label()}): ${e.localizedMessage ?: e.javaClass.simpleName}",
                simUsedLabel = assignedSim.label()
            )
            return
        }

        val sentPendingIntent = createSentPendingIntent(
            batchId = batchId,
            contactId = contact.id,
            simLabel = assignedSim.label()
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
            repository.updateRecipientStatus(
                batchId = batchId,
                contactId = contact.id,
                status = DeliveryStatus.ERROR,
                detail = "SecurityException (${assignedSim.label()}): ${se.localizedMessage ?: "Permiso SEND_SMS rechazado"}",
                simUsedLabel = assignedSim.label()
            )
        } catch (e: Exception) {
            repository.updateRecipientStatus(
                batchId = batchId,
                contactId = contact.id,
                status = DeliveryStatus.ERROR,
                detail = "Error al enviar (${e.javaClass.simpleName}): ${e.localizedMessage ?: "desconocido"}",
                simUsedLabel = assignedSim.label()
            )
        }
    }

    private fun createSentPendingIntent(
        batchId: String,
        contactId: String,
        simLabel: String
    ): PendingIntent {
        val requestCode = requestCodeCounter.incrementAndGet()
        val sentIntent = Intent(ACTION_SMS_SENT).apply {
            setPackage(appContext.packageName)
            putExtra(EXTRA_BATCH_ID, batchId)
            putExtra(EXTRA_CONTACT_ID, contactId)
            putExtra(EXTRA_SIM_LABEL, simLabel)
        }

        val flags = PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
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
