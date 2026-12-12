package com.bitsaje.app.model

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class PhoneFormatMode {
    NATIONAL_10,
    INTERNATIONAL_52
}

@Serializable
enum class SimDispatchStrategy {
    SINGLE_SIM,
    ROTATING_DUAL_SIM
}

@Serializable
data class TeamContact(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val role: String,
    val phone10: String
) {
    fun normalized10Digits(): String = phone10.filter { it.isDigit() }.takeLast(10)

    fun toDialString(mode: PhoneFormatMode): String {
        val digits = normalized10Digits()
        return when (mode) {
            PhoneFormatMode.NATIONAL_10 -> digits
            PhoneFormatMode.INTERNATIONAL_52 -> "+52$digits"
        }
    }

    fun formattedDisplay(mode: PhoneFormatMode): String {
        val d = normalized10Digits()
        val spaced = if (d.length == 10) {
            "${d.substring(0, 2)} ${d.substring(2, 6)} ${d.substring(6, 10)}"
        } else {
            d
        }
        return when (mode) {
            PhoneFormatMode.NATIONAL_10 -> spaced
            PhoneFormatMode.INTERNATIONAL_52 -> "+52 $spaced"
        }
    }
}

@Serializable
enum class DeliveryStatus {
    SENDING,
    SENT,
    ERROR
}

@Serializable
data class RecipientResult(
    val contactId: String,
    val contactName: String,
    val contactRole: String,
    val phoneNumber: String,
    val simUsedLabel: String = "",
    val status: DeliveryStatus,
    val statusDetail: String,
    val timestampMillis: Long = System.currentTimeMillis()
)

@Serializable
data class CampaignHistoryBatch(
    val id: String = UUID.randomUUID().toString(),
    val campaignTitle: String = "Campaña Masiva",
    val message: String,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val simStrategyLabel: String,
    val dialFormatLabel: String = "10 dígitos",
    val results: List<RecipientResult>
)

data class SimSlotOption(
    val subscriptionId: Int,
    val slotIndex: Int,
    val displayName: String,
    val carrierName: String
) {
    fun label(): String {
        return if (slotIndex >= 0) {
            "SIM ${slotIndex + 1} · $carrierName"
        } else {
            displayName
        }
    }
}

data class CampaignDispatchProgress(
    val isSending: Boolean = false,
    val total: Int = 0,
    val completed: Int = 0,
    val sentCount: Int = 0,
    val currentRecipientName: String = "",
    val activeSimLabel: String = "",
    val isWaitingInterval: Boolean = false
)

object CampaignTemplates {
    val defaults: List<String> = listOf(
        "Hola {nombre}, tenemos disponibilidad inmediata. Responde SI para confirmar.",
        "Aviso importante para {nombre}: tu solicitud fue priorizada hoy.",
        "Recordatorio urgente: comunícate por este medio para finalizar tu gestión.",
        "Campaña activa: confirma recepción respondiendo este mensaje."
    )
}
