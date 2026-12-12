package com.bitsaje.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SimCard
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.SyncAlt
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bitsaje.app.model.CampaignDispatchProgress
import com.bitsaje.app.model.CampaignTemplates
import com.bitsaje.app.model.PhoneFormatMode
import com.bitsaje.app.model.SimDispatchStrategy
import com.bitsaje.app.model.SimSlotOption
import com.bitsaje.app.model.TeamContact
import com.bitsaje.app.ui.theme.AlabasterBright
import com.bitsaje.app.ui.theme.AlabasterPrimary
import com.bitsaje.app.ui.theme.AshMuted
import com.bitsaje.app.ui.theme.CrimsonError
import com.bitsaje.app.ui.theme.CrimsonSoft
import com.bitsaje.app.ui.theme.IvoryText
import com.bitsaje.app.ui.theme.ObsidianElevated
import com.bitsaje.app.ui.theme.ObsidianSurface
import com.bitsaje.app.ui.theme.ObsidianVoid
import com.bitsaje.app.ui.theme.PlatinumSilver
import com.bitsaje.app.ui.theme.SilverHairline
import com.bitsaje.app.ui.theme.SilverStrongHairline

@Composable
fun CampaignScreen(
    contacts: List<TeamContact>,
    selectedIds: Set<String>,
    campaignTitle: String,
    messageText: String,
    simSlots: List<SimSlotOption>,
    selectedSimIndex: Int,
    simStrategy: SimDispatchStrategy,
    phoneFormatMode: PhoneFormatMode,
    intervalMs: Long,
    autoCleanEvery200: Boolean,
    sentSinceLastClean: Int,
    totalAutoCleans: Int,
    dispatchProgress: CampaignDispatchProgress,
    hasSmsPermission: Boolean,
    hasPhoneStatePermission: Boolean,
    onTitleChange: (String) -> Unit,
    onMessageChange: (String) -> Unit,
    onApplyTemplate: (String) -> Unit,
    onSelectSimIndex: (Int) -> Unit,
    onSimStrategyChange: (SimDispatchStrategy) -> Unit,
    onPhoneFormatModeChange: (PhoneFormatMode) -> Unit,
    onIntervalChange: (Long) -> Unit,
    onAutoCleanChange: (Boolean) -> Unit,
    onManualPurgeNow: () -> Unit,
    onToggleContact: (String) -> Unit,
    onToggleSelectAll: (Boolean) -> Unit,
    onRequestSmsPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onRequestPhoneStatePermission: () -> Unit,
    onNavigateToWebPad: () -> Unit,
    onConfirmStartCampaign: () -> Unit,
    onStopCampaign: () -> Unit
) {
    var showConfirmDialog by remember { mutableStateOf(false) }

    val selectedContacts = contacts.filter { it.id in selectedIds }
    val allSelected = contacts.isNotEmpty() && selectedIds.size == contacts.size
    val hasDualSim = simSlots.size >= 2
    val isRotatingActive = simStrategy == SimDispatchStrategy.ROTATING_DUAL_SIM && hasDualSim
    val canStart = messageText.isNotBlank() &&
        selectedContacts.isNotEmpty() &&
        !dispatchProgress.isSending

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(top = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!hasSmsPermission) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CrimsonSoft),
                        border = BorderStroke(1.dp, CrimsonError.copy(alpha = 0.6f)),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.Warning,
                                    contentDescription = null,
                                    tint = CrimsonError,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Permiso SEND_SMS requerido",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = IvoryText
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Si Android bloqueó el permiso por Ajustes restringidos, abre Ajustes > ⋮ > Permitir ajustes restringidos > Permisos > SMS.",
                                fontSize = 12.sp,
                                color = AshMuted
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = onRequestSmsPermission,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = AlabasterPrimary,
                                        contentColor = ObsidianVoid
                                    ),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text("Autorizar", fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = onOpenAppSettings,
                                    border = BorderStroke(1.dp, SilverStrongHairline),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Settings,
                                        contentDescription = null,
                                        tint = AlabasterBright,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Ajustes", color = AlabasterBright)
                                }
                            }
                        }
                    }
                }
            }

            if (dispatchProgress.isSending) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "ENVÍO SÍNCRONO · ${dispatchProgress.completed}/${dispatchProgress.total}",
                                fontWeight = FontWeight.ExtraBold,
                                fontStyle = FontStyle.Italic,
                                fontSize = 11.sp,
                                letterSpacing = 0.8.sp,
                                color = AlabasterBright
                            )
                            TextButton(onClick = onStopCampaign) {
                                Icon(
                                    imageVector = Icons.Rounded.StopCircle,
                                    contentDescription = null,
                                    tint = CrimsonError,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Detener", color = CrimsonError, fontSize = 12.sp)
                            }
                        }

                        val fraction = if (dispatchProgress.total > 0) {
                            dispatchProgress.completed.toFloat() / dispatchProgress.total.toFloat()
                        } else {
                            0f
                        }
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp),
                            color = AlabasterBright,
                            trackColor = ObsidianElevated
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "${dispatchProgress.activeSimLabel} → ${dispatchProgress.currentRecipientName}",
                            fontSize = 12.sp,
                            color = IvoryText
                        )
                        if (dispatchProgress.statusNote.isNotBlank()) {
                            Text(
                                text = dispatchProgress.statusNote,
                                fontSize = 11.sp,
                                color = AshMuted
                            )
                        }
                    }
                }
            }

            // Apartado: Mensaje de Campaña
            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(color = SilverHairline)
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Mensaje",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                            color = AlabasterBright
                        )
                        Text(
                            text = "${messageText.length}/160",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            color = if (messageText.length >= 150) CrimsonError else AshMuted
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = campaignTitle,
                        onValueChange = onTitleChange,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Nombre de campaña") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AlabasterBright,
                            unfocusedBorderColor = SilverHairline,
                            focusedTextColor = IvoryText,
                            unfocusedTextColor = IvoryText,
                            focusedLabelColor = AlabasterBright,
                            unfocusedLabelColor = AshMuted
                        ),
                        shape = RoundedCornerShape(10.dp)
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CampaignTemplates.defaults.forEach { template ->
                            val isSelected = messageText == template
                            FilterChip(
                                selected = isSelected,
                                onClick = { onApplyTemplate(template) },
                                label = {
                                    Text(
                                        text = template,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        fontSize = 12.sp
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = ObsidianElevated,
                                    labelColor = IvoryText,
                                    selectedContainerColor = AlabasterPrimary,
                                    selectedLabelColor = ObsidianVoid
                                )
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = messageText,
                        onValueChange = onMessageChange,
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                        maxLines = 5,
                        placeholder = {
                            Text(
                                "Escribe el mensaje (máx. 160 caracteres)...",
                                color = AshMuted
                            )
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AlabasterBright,
                            unfocusedBorderColor = SilverHairline,
                            focusedTextColor = IvoryText,
                            unfocusedTextColor = IvoryText
                        ),
                        shape = RoundedCornerShape(12.dp)
                    )
                }
            }

            // Apartado: Líneas Dual SIM y Auto-limpieza cada 200 SMS
            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(color = SilverHairline)
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.SimCard,
                                contentDescription = null,
                                tint = PlatinumSilver,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Líneas y rotación síncrona",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AlabasterBright
                            )
                        }
                        if (!hasPhoneStatePermission) {
                            TextButton(onClick = onRequestPhoneStatePermission) {
                                Text("Detectar SIMs", fontSize = 12.sp, color = AlabasterBright)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Button(
                        onClick = {
                            if (!hasPhoneStatePermission) {
                                onRequestPhoneStatePermission()
                            } else if (hasDualSim) {
                                val nextStrategy = if (isRotatingActive) {
                                    SimDispatchStrategy.SINGLE_SIM
                                } else {
                                    SimDispatchStrategy.ROTATING_DUAL_SIM
                                }
                                onSimStrategyChange(nextStrategy)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isRotatingActive) AlabasterPrimary else ObsidianElevated,
                            contentColor = if (isRotatingActive) ObsidianVoid else IvoryText
                        ),
                        border = BorderStroke(
                            1.dp,
                            if (isRotatingActive) AlabasterBright else SilverHairline
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SyncAlt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = when {
                                !hasPhoneStatePermission -> "Detectar tarjetas SIM"
                                !hasDualSim -> "1 SIM disponible"
                                isRotatingActive -> "Rotación Dual SIM activa (SIM 1 ↔ SIM 2)"
                                else -> "Activar Rotación Dual SIM"
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    if (!isRotatingActive) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            simSlots.forEachIndexed { index, slot ->
                                FilterChip(
                                    selected = index == selectedSimIndex,
                                    onClick = { onSelectSimIndex(index) },
                                    label = { Text(slot.label(), fontSize = 12.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = ObsidianElevated,
                                        labelColor = IvoryText,
                                        selectedContainerColor = AlabasterPrimary,
                                        selectedLabelColor = ObsidianVoid
                                    )
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = phoneFormatMode == PhoneFormatMode.NATIONAL_10,
                            onClick = { onPhoneFormatModeChange(PhoneFormatMode.NATIONAL_10) },
                            label = { Text("10 dígitos", fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = ObsidianElevated,
                                labelColor = IvoryText,
                                selectedContainerColor = AlabasterPrimary,
                                selectedLabelColor = ObsidianVoid
                            )
                        )
                        FilterChip(
                            selected = phoneFormatMode == PhoneFormatMode.INTERNATIONAL_52,
                            onClick = { onPhoneFormatModeChange(PhoneFormatMode.INTERNATIONAL_52) },
                            label = { Text("+52", fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = ObsidianElevated,
                                labelColor = IvoryText,
                                selectedContainerColor = AlabasterPrimary,
                                selectedLabelColor = ObsidianVoid
                            )
                        )
                        listOf(1_500L to "1.5 s", 2_000L to "2.0 s", 3_000L to "3.0 s").forEach { (ms, label) ->
                            FilterChip(
                                selected = intervalMs == ms,
                                onClick = { onIntervalChange(ms) },
                                label = { Text(label, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = ObsidianElevated,
                                    labelColor = IvoryText,
                                    selectedContainerColor = AlabasterPrimary,
                                    selectedLabelColor = ObsidianVoid
                                )
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto-eliminar mensajes cada 200 SMS",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = IvoryText
                            )
                            Text(
                                text = "Progreso ciclo: $sentSinceLastClean/200 · Limpiezas: $totalAutoCleans",
                                fontSize = 11.sp,
                                color = AshMuted
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = onManualPurgeNow) {
                                Icon(
                                    imageVector = Icons.Rounded.CleaningServices,
                                    contentDescription = null,
                                    tint = PlatinumSilver,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Limpiar", fontSize = 12.sp, color = PlatinumSilver)
                            }
                            Switch(
                                checked = autoCleanEvery200,
                                onCheckedChange = onAutoCleanChange,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = ObsidianVoid,
                                    checkedTrackColor = AlabasterPrimary,
                                    uncheckedThumbColor = AshMuted,
                                    uncheckedTrackColor = ObsidianElevated
                                )
                            )
                        }
                    }
                }
            }

            // Apartado: Destinatarios
            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(color = SilverHairline)
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Destinatarios",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                            color = AlabasterBright
                        )
                        Text(
                            text = "${selectedContacts.size}/${contacts.size}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AshMuted
                        )
                    }

                    if (contacts.isEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = onNavigateToWebPad,
                            border = BorderStroke(1.dp, SilverStrongHairline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Cargar lista o QR en Web Pad", color = AlabasterBright)
                        }
                    } else {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleSelectAll(!allSelected) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = allSelected,
                                onCheckedChange = { onToggleSelectAll(it) },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = AlabasterPrimary,
                                    checkmarkColor = ObsidianVoid
                                )
                            )
                            Text(
                                text = "Seleccionar todos",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                color = IvoryText
                            )
                        }
                    }
                }
            }

            if (contacts.isNotEmpty()) {
                items(contacts, key = { it.id }) { contact ->
                    val checked = contact.id in selectedIds
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleContact(contact.id) }
                    ) {
                        HorizontalDivider(color = SilverHairline.copy(alpha = 0.5f))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { onToggleContact(contact.id) },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = AlabasterPrimary,
                                    checkmarkColor = ObsidianVoid
                                )
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = contact.name,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 14.sp,
                                    color = IvoryText
                                )
                                Text(
                                    text = contact.formattedDisplay(phoneFormatMode),
                                    fontSize = 12.sp,
                                    color = AshMuted
                                )
                            }
                        }
                    }
                }
            }
        }

        Surface(
            color = ObsidianVoid,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp, bottom = 12.dp)
        ) {
            Button(
                onClick = {
                    if (!hasSmsPermission) {
                        onRequestSmsPermission()
                    } else {
                        showConfirmDialog = true
                    }
                },
                enabled = canStart,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AlabasterPrimary,
                    contentColor = ObsidianVoid,
                    disabledContainerColor = AlabasterPrimary.copy(alpha = 0.22f),
                    disabledContentColor = AshMuted
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
            ) {
                Icon(
                    imageVector = if (dispatchProgress.isSending) Icons.Rounded.Bolt else Icons.Rounded.Send,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = if (dispatchProgress.isSending) {
                        "ENVIANDO SÍNCRONAMENTE (${dispatchProgress.completed}/${dispatchProgress.total})..."
                    } else {
                        "INICIAR ENVÍO MASIVO (${selectedContacts.size})"
                    },
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 14.sp,
                    letterSpacing = 0.8.sp
                )
            }
        }
    }

    if (showConfirmDialog) {
        val strategyText = if (isRotatingActive) {
            "Rotación Dual SIM (${simSlots.joinToString(" ↔ ") { "SIM ${it.slotIndex + 1}" }})"
        } else {
            simSlots.getOrNull(selectedSimIndex)?.label() ?: "SIM predeterminada"
        }

        AlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            containerColor = ObsidianSurface,
            titleContentColor = AlabasterBright,
            textContentColor = IvoryText,
            icon = {
                Icon(
                    imageVector = Icons.Rounded.Bolt,
                    contentDescription = null,
                    tint = AlabasterBright
                )
            },
            title = {
                Text(
                    text = "Confirmar Campaña Masiva",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Se enviarán ${selectedContacts.size} SMS de forma síncrona mediante $strategyText.",
                        fontSize = 14.sp
                    )
                    if (autoCleanEvery200) {
                        Text(
                            text = "Auto-limpieza activada cada 200 mensajes.",
                            fontSize = 12.sp,
                            color = PlatinumSilver
                        )
                    }
                    Surface(
                        color = ObsidianVoid,
                        border = BorderStroke(1.dp, SilverHairline),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = "\"$messageText\"",
                                fontSize = 13.sp,
                                color = IvoryText
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = selectedContacts.take(4).joinToString("\n") {
                                    "• ${it.name} (${it.toDialString(phoneFormatMode)})"
                                } + if (selectedContacts.size > 4) "\n• y ${selectedContacts.size - 4} más" else "",
                                fontSize = 12.sp,
                                color = AshMuted
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirmDialog = false
                        onConfirmStartCampaign()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AlabasterPrimary,
                        contentColor = ObsidianVoid
                    )
                ) {
                    Text("Lanzar Campaña", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmDialog = false }) {
                    Text("Cancelar", color = AshMuted)
                }
            }
        )
    }
}
