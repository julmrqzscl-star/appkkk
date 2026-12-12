package com.bitsaje.app.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bitsaje.app.model.PhoneFormatMode
import com.bitsaje.app.model.RemoteCampaign
import com.bitsaje.app.model.TeamContact
import com.bitsaje.app.ui.theme.AlabasterBright
import com.bitsaje.app.ui.theme.AlabasterPrimary
import com.bitsaje.app.ui.theme.AshMuted
import com.bitsaje.app.ui.theme.CrimsonError
import com.bitsaje.app.ui.theme.IvoryText
import com.bitsaje.app.ui.theme.ObsidianSurface
import com.bitsaje.app.ui.theme.ObsidianVoid
import com.bitsaje.app.ui.theme.PlatinumSilver
import com.bitsaje.app.ui.theme.SilverHairline
import com.bitsaje.app.ui.theme.SilverStrongHairline
import com.bitsaje.app.ui.theme.SpotlightSoft
import com.bitsaje.app.webpad.WebPadServerState

@Composable
fun WebPadScreen(
    contacts: List<TeamContact>,
    remoteCampaigns: List<RemoteCampaign>,
    phoneFormatMode: PhoneFormatMode,
    serverState: WebPadServerState,
    pairingCode: String,
    remoteRelayUrl: String,
    isCloudRelayActive: Boolean,
    importBannerMessage: String?,
    onDismissBanner: () -> Unit,
    onToggleWebPadServer: () -> Unit,
    onSaveRemoteRelayConfig: (code: String, url: String, enablePolling: Boolean) -> Unit,
    onToggleCloudRelay: () -> Unit,
    onImportBulkContacts: (rawText: String, replaceAll: Boolean) -> Unit,
    onImportQrSyncLink: (rawQrOrUrl: String) -> Boolean,
    onLoadCampaign: (RemoteCampaign) -> Unit,
    onActivateRemoteCampaign: (RemoteCampaign) -> Unit,
    onDeleteRemoteCampaign: (String) -> Unit,
    onSaveContact: (existingId: String?, name: String, phone10: String) -> Unit,
    onDeleteContact: (String) -> Unit,
    onClearAllContacts: () -> Unit
) {
    val context = LocalContext.current
    var editingContact by remember { mutableStateOf<TeamContact?>(null) }
    var showFormDialog by remember { mutableStateOf(false) }
    var showPasteDialog by remember { mutableStateOf(false) }
    var showQrDialog by remember { mutableStateOf(false) }
    var showClearContactsDialog by remember { mutableStateOf(false) }
    var contactToDelete by remember { mutableStateOf<TeamContact?>(null) }

    var codeDraft by remember(pairingCode) { mutableStateOf(pairingCode) }
    var urlDraft by remember(remoteRelayUrl) { mutableStateOf(remoteRelayUrl) }

    val fileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val content = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()
            if (!content.isNullOrBlank()) {
                onImportBulkContacts(content, false)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!importBannerMessage.isNullOrBlank()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = SpotlightSoft),
                        border = BorderStroke(1.dp, AlabasterBright),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = importBannerMessage,
                                fontSize = 13.sp,
                                color = IvoryText,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onDismissBanner) {
                                Text("OK", color = AlabasterBright, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Apartado: Host Local Wi-Fi (:8765)
            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Wifi,
                                contentDescription = null,
                                tint = if (serverState.isRunning) AlabasterBright else PlatinumSilver,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Host Local Wi-Fi",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                                color = AlabasterBright
                            )
                        }
                        TextButton(onClick = onToggleWebPadServer) {
                            Text(
                                text = if (serverState.isRunning) "Pausar" else "Encender",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = AlabasterBright
                            )
                        }
                    }

                    if (serverState.isRunning && serverState.url.isNotBlank()) {
                        Text(
                            text = serverState.url,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = IvoryText
                        )
                        if (serverState.lastSyncMessage.isNotBlank()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = serverState.lastSyncMessage,
                                fontSize = 11.sp,
                                color = AshMuted
                            )
                        }
                    } else {
                        Text(
                            text = "Enciende el host para recibir listas y activaciones desde tu Wi-Fi.",
                            fontSize = 12.sp,
                            color = AshMuted
                        )
                    }
                }
            }

            // Apartado: Vínculo Remoto Cloud (activación de campañas desde otra red)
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
                                imageVector = Icons.Rounded.CloudSync,
                                contentDescription = null,
                                tint = if (isCloudRelayActive) AlabasterBright else PlatinumSilver,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Activación Remota Web Pad",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                                color = AlabasterBright
                            )
                        }
                        TextButton(onClick = onToggleCloudRelay) {
                            Text(
                                text = if (isCloudRelayActive) "En línea" else "Conectar",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = AlabasterBright
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = urlDraft,
                        onValueChange = { urlDraft = it },
                        label = { Text("URL Web Pad (https://...)") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AlabasterBright,
                            unfocusedBorderColor = SilverHairline,
                            focusedTextColor = IvoryText,
                            unfocusedTextColor = IvoryText
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = codeDraft,
                            onValueChange = { codeDraft = it.uppercase() },
                            label = { Text("Código") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AlabasterBright,
                                unfocusedBorderColor = SilverHairline,
                                focusedTextColor = IvoryText,
                                unfocusedTextColor = IvoryText
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { onSaveRemoteRelayConfig(codeDraft, urlDraft, true) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AlabasterPrimary,
                                contentColor = ObsidianVoid
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Vincular", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }

            // Apartado: Cargar lista CSV / Pegar / QR
            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(color = SilverHairline)
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Subir lista o Código QR",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        color = AlabasterBright
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                fileLauncher.launch(arrayOf("text/*", "application/json", "*/*"))
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AlabasterPrimary,
                                contentColor = ObsidianVoid
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.UploadFile,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("CSV/TXT", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = { showPasteDialog = true },
                            border = BorderStroke(1.dp, SilverStrongHairline),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentPaste,
                                contentDescription = null,
                                tint = AlabasterBright,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Pegar", fontSize = 12.sp, color = AlabasterBright)
                        }
                        OutlinedButton(
                            onClick = { showQrDialog = true },
                            border = BorderStroke(1.dp, SilverStrongHairline),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.QrCode2,
                                contentDescription = null,
                                tint = AlabasterBright,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("QR", fontSize = 12.sp, color = AlabasterBright)
                        }
                    }
                }
            }

            // Apartado: Campañas subidas desde Web Pad
            if (remoteCampaigns.isNotEmpty()) {
                item {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        HorizontalDivider(color = SilverHairline)
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "Campañas subidas (${remoteCampaigns.size})",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AlabasterBright
                        )
                    }
                }

                items(remoteCampaigns, key = { it.id }) { camp ->
                    Column(modifier = Modifier.fillMaxWidth()) {
                        HorizontalDivider(color = SilverHairline.copy(alpha = 0.5f))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${camp.title} · ${camp.status.name}",
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 13.sp,
                                    color = IvoryText
                                )
                                Text(
                                    text = camp.message,
                                    fontSize = 11.sp,
                                    color = AshMuted,
                                    maxLines = 2
                                )
                            }
                            TextButton(onClick = { onLoadCampaign(camp) }) {
                                Text("Abrir", fontSize = 12.sp, color = PlatinumSilver)
                            }
                            IconButton(onClick = { onActivateRemoteCampaign(camp) }) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = "Activar campaña",
                                    tint = AlabasterBright
                                )
                            }
                            IconButton(onClick = { onDeleteRemoteCampaign(camp.id) }) {
                                Icon(
                                    imageVector = Icons.Rounded.Delete,
                                    contentDescription = "Eliminar campaña",
                                    tint = CrimsonError
                                )
                            }
                        }
                    }
                }
            }

            // Apartado: Contactos guardados
            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(color = SilverHairline)
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Contactos (${contacts.size})",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AlabasterBright
                        )
                        if (contacts.isNotEmpty()) {
                            TextButton(onClick = { showClearContactsDialog = true }) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteSweep,
                                    contentDescription = null,
                                    tint = CrimsonError,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Vaciar", color = CrimsonError, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            if (contacts.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Sin contactos cargados",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            color = IvoryText
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Sube un archivo CSV/TXT, escanea un QR o toca + para agregar.",
                            fontSize = 12.sp,
                            color = AshMuted
                        )
                    }
                }
            } else {
                items(contacts, key = { it.id }) { contact ->
                    Column(modifier = Modifier.fillMaxWidth()) {
                        HorizontalDivider(color = SilverHairline.copy(alpha = 0.5f))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = contact.name,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 14.sp,
                                    color = IvoryText
                                )
                                Text(
                                    text = contact.formattedDisplay(phoneFormatMode),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    color = AshMuted
                                )
                            }

                            IconButton(
                                onClick = {
                                    editingContact = contact
                                    showFormDialog = true
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = "Editar",
                                    tint = PlatinumSilver
                                )
                            }

                            IconButton(onClick = { contactToDelete = contact }) {
                                Icon(
                                    imageVector = Icons.Rounded.Delete,
                                    contentDescription = "Eliminar",
                                    tint = CrimsonError
                                )
                            }
                        }
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = {
                editingContact = null
                showFormDialog = true
            },
            containerColor = AlabasterPrimary,
            contentColor = ObsidianVoid,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
        ) {
            Icon(Icons.Rounded.Add, contentDescription = "Agregar contacto")
        }
    }

    if (showQrDialog) {
        QrLinkImportDialog(
            onDismiss = { showQrDialog = false },
            onConfirm = { rawLink ->
                val ok = onImportQrSyncLink(rawLink)
                if (ok) showQrDialog = false
            }
        )
    }

    if (showPasteDialog) {
        BulkPasteDialog(
            onDismiss = { showPasteDialog = false },
            onConfirm = { rawText, replaceAll ->
                onImportBulkContacts(rawText, replaceAll)
                showPasteDialog = false
            }
        )
    }

    if (showFormDialog) {
        ContactFormDialog(
            initial = editingContact,
            onDismiss = { showFormDialog = false },
            onConfirm = { name, phone10 ->
                onSaveContact(editingContact?.id, name, phone10)
                showFormDialog = false
            }
        )
    }

    if (showClearContactsDialog) {
        AlertDialog(
            onDismissRequest = { showClearContactsDialog = false },
            containerColor = ObsidianSurface,
            titleContentColor = AlabasterBright,
            textContentColor = IvoryText,
            title = { Text("Vaciar lista de contactos", fontWeight = FontWeight.Bold) },
            text = { Text("¿Seguro que deseas eliminar los ${contacts.size} contactos guardados?") },
            confirmButton = {
                Button(
                    onClick = {
                        onClearAllContacts()
                        showClearContactsDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonError)
                ) {
                    Text("Vaciar lista")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearContactsDialog = false }) {
                    Text("Cancelar", color = AshMuted)
                }
            }
        )
    }

    contactToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { contactToDelete = null },
            containerColor = ObsidianSurface,
            titleContentColor = AlabasterBright,
            textContentColor = IvoryText,
            title = { Text("Eliminar contacto", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "¿Deseas eliminar a ${target.name} (${target.formattedDisplay(phoneFormatMode)})?"
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteContact(target.id)
                        contactToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonError)
                ) {
                    Text("Eliminar")
                }
            },
            dismissButton = {
                TextButton(onClick = { contactToDelete = null }) {
                    Text("Cancelar", color = AshMuted)
                }
            }
        )
    }
}

@Composable
private fun QrLinkImportDialog(
    onDismiss: () -> Unit,
    onConfirm: (rawLink: String) -> Unit
) {
    var qrInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ObsidianSurface,
        titleContentColor = AlabasterBright,
        textContentColor = IvoryText,
        title = { Text("Importar Código QR o Enlace", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Escanea el QR con tu cámara (se abrirá directo en Bitsaje) o pega aquí el enlace (?sync=...) / token generado en Web Pad.",
                    fontSize = 12.sp,
                    color = AshMuted
                )
                OutlinedTextField(
                    value = qrInput,
                    onValueChange = { qrInput = it },
                    minLines = 3,
                    maxLines = 6,
                    placeholder = {
                        Text("bitsaje://sync?sync=... o https://...", color = AshMuted)
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AlabasterBright,
                        unfocusedBorderColor = SilverHairline,
                        focusedTextColor = IvoryText,
                        unfocusedTextColor = IvoryText
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(qrInput) },
                enabled = qrInput.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AlabasterPrimary,
                    contentColor = ObsidianVoid
                )
            ) {
                Text("Sincronizar QR", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar", color = AshMuted)
            }
        }
    )
}

@Composable
private fun BulkPasteDialog(
    onDismiss: () -> Unit,
    onConfirm: (rawText: String, replaceAll: Boolean) -> Unit
) {
    var rawText by remember { mutableStateOf("") }
    var replaceAll by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ObsidianSurface,
        titleContentColor = AlabasterBright,
        textContentColor = IvoryText,
        title = { Text("Pegar lista desde Web Pad", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Pega líneas tipo: Nombre, 5613807315 o el JSON exportado desde Bitsaje Web Pad.",
                    fontSize = 12.sp,
                    color = AshMuted
                )
                OutlinedTextField(
                    value = rawText,
                    onValueChange = { rawText = it },
                    minLines = 5,
                    maxLines = 8,
                    placeholder = {
                        Text("Carlos Méndez, 5512345678\n5613807315", color = AshMuted)
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AlabasterBright,
                        unfocusedBorderColor = SilverHairline,
                        focusedTextColor = IvoryText,
                        unfocusedTextColor = IvoryText
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = replaceAll,
                        onCheckedChange = { replaceAll = it },
                        colors = CheckboxDefaults.colors(
                            checkedColor = AlabasterPrimary,
                            checkmarkColor = ObsidianVoid
                        )
                    )
                    Text("Reemplazar lista existente", fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(rawText, replaceAll) },
                enabled = rawText.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AlabasterPrimary,
                    contentColor = ObsidianVoid
                )
            ) {
                Text("Importar", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar", color = AshMuted)
            }
        }
    )
}

@Composable
private fun ContactFormDialog(
    initial: TeamContact?,
    onDismiss: () -> Unit,
    onConfirm: (name: String, phone10: String) -> Unit
) {
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var phone by remember(initial) { mutableStateOf(initial?.phone10.orEmpty()) }

    val cleanPhone = phone.filter { it.isDigit() }.takeLast(10)
    val isValid = name.isNotBlank() && cleanPhone.length == 10

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ObsidianSurface,
        titleContentColor = AlabasterBright,
        textContentColor = IvoryText,
        title = {
            Text(
                text = if (initial == null) "Nuevo contacto" else "Editar contacto",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nombre completo") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AlabasterBright,
                        unfocusedBorderColor = SilverHairline,
                        focusedTextColor = IvoryText,
                        unfocusedTextColor = IvoryText
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = cleanPhone,
                    onValueChange = { input ->
                        phone = input.filter { it.isDigit() }.take(10)
                    },
                    label = { Text("Celular a 10 dígitos") },
                    supportingText = {
                        Text("${cleanPhone.length}/10 dígitos (sin 044 ni +52)")
                    },
                    isError = cleanPhone.isNotEmpty() && cleanPhone.length != 10,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AlabasterBright,
                        unfocusedBorderColor = SilverHairline,
                        focusedTextColor = IvoryText,
                        unfocusedTextColor = IvoryText
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name, cleanPhone) },
                enabled = isValid,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AlabasterPrimary,
                    contentColor = ObsidianVoid
                )
            ) {
                Text("Guardar", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar", color = AshMuted)
            }
        }
    )
}
