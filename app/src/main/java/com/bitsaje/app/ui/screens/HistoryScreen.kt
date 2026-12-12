package com.bitsaje.app.ui.screens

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bitsaje.app.model.CampaignHistoryBatch
import com.bitsaje.app.model.DeliveryStatus
import com.bitsaje.app.ui.theme.AlabasterBright
import com.bitsaje.app.ui.theme.AlabasterPrimary
import com.bitsaje.app.ui.theme.AmberPending
import com.bitsaje.app.ui.theme.AmberSoft
import com.bitsaje.app.ui.theme.AshMuted
import com.bitsaje.app.ui.theme.CrimsonError
import com.bitsaje.app.ui.theme.CrimsonSoft
import com.bitsaje.app.ui.theme.EmeraldSoft
import com.bitsaje.app.ui.theme.EmeraldSuccess
import com.bitsaje.app.ui.theme.IvoryText
import com.bitsaje.app.ui.theme.ObsidianSurface
import com.bitsaje.app.ui.theme.PlatinumSilver
import com.bitsaje.app.ui.theme.SilverHairline
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HistoryScreen(
    history: List<CampaignHistoryBatch>,
    onClearHistory: () -> Unit
) {
    var showClearDialog by remember { mutableStateOf(false) }
    val dateFormatter = remember {
        SimpleDateFormat("dd/MM/yyyy · HH:mm:ss", Locale("es", "MX"))
    }

    if (history.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Rounded.History,
                contentDescription = null,
                tint = AlabasterPrimary,
                modifier = Modifier.size(48.dp)
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Sin campañas registradas",
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                color = AlabasterBright
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Cada envío se registra al instante como Enviando... y muestra qué SIM lo despachó junto con su confirmación real.",
                fontSize = 13.sp,
                color = AshMuted
            )
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${history.size} campaña(s) registradas",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = AshMuted
                )
                TextButton(onClick = { showClearDialog = true }) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteSweep,
                        contentDescription = null,
                        tint = CrimsonError,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Limpiar historial", color = CrimsonError)
                }
            }
        }

        items(history, key = { it.id }) { batch ->
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(color = SilverHairline)
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = batch.campaignTitle,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AlabasterBright
                    )
                    Text(
                        text = dateFormatter.format(Date(batch.createdAtMillis)),
                        fontSize = 11.sp,
                        color = AshMuted
                    )
                }

                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${batch.simStrategyLabel} · ${batch.dialFormatLabel}",
                    fontSize = 11.sp,
                    color = PlatinumSilver
                )

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = batch.message,
                    fontSize = 13.sp,
                    color = IvoryText
                )

                Spacer(modifier = Modifier.height(10.dp))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    batch.results.forEach { result ->
                        val (icon, tint, _, label) = when (result.status) {
                            DeliveryStatus.SENT -> QuadStatus(
                                Icons.Rounded.CheckCircle,
                                EmeraldSuccess,
                                EmeraldSoft,
                                "Enviado"
                            )
                            DeliveryStatus.ERROR -> QuadStatus(
                                Icons.Rounded.Error,
                                CrimsonError,
                                CrimsonSoft,
                                "Error"
                            )
                            DeliveryStatus.SENDING -> QuadStatus(
                                Icons.Rounded.Schedule,
                                AmberPending,
                                AmberSoft,
                                "Enviando..."
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${result.contactName} (${result.phoneNumber})",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = IvoryText
                                )
                                val simTag = if (result.simUsedLabel.isNotBlank()) {
                                    "${result.simUsedLabel} · "
                                } else {
                                    ""
                                }
                                Text(
                                    text = "$simTag${result.statusDetail}",
                                    fontSize = 11.sp,
                                    color = AshMuted
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = tint,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = label,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = tint
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            containerColor = ObsidianSurface,
            titleContentColor = AlabasterBright,
            textContentColor = IvoryText,
            title = { Text("Limpiar historial", fontWeight = FontWeight.Bold) },
            text = { Text("¿Deseas borrar todos los registros de campañas locales?") },
            confirmButton = {
                Button(
                    onClick = {
                        onClearHistory()
                        showClearDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonError)
                ) {
                    Text("Borrar todo")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text("Cancelar", color = AshMuted)
                }
            }
        )
    }
}

private data class QuadStatus(
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val tint: Color,
    val background: Color,
    val label: String
)
