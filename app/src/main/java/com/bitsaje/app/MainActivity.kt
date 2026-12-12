package com.bitsaje.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bitsaje.app.ui.components.GreyhoundCornerBadge
import com.bitsaje.app.ui.components.ObsidianMarbleBackdrop
import com.bitsaje.app.ui.screens.CampaignScreen
import com.bitsaje.app.ui.screens.HistoryScreen
import com.bitsaje.app.ui.screens.WebPadScreen
import com.bitsaje.app.ui.theme.AlabasterBright
import com.bitsaje.app.ui.theme.AlabasterPrimary
import com.bitsaje.app.ui.theme.AshMuted
import com.bitsaje.app.ui.theme.BitsajeTheme
import com.bitsaje.app.ui.theme.IvoryText
import com.bitsaje.app.ui.theme.ObsidianMarble
import com.bitsaje.app.ui.theme.ObsidianSurface
import com.bitsaje.app.ui.theme.ObsidianVoid
import com.bitsaje.app.ui.theme.SilverHairline
import com.bitsaje.app.viewmodel.AppTab
import com.bitsaje.app.viewmodel.BitsajeViewModel
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private val pendingDeepLinkUri = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.data?.toString()?.let { pendingDeepLinkUri.value = it }

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(0xFF030304.toInt()),
            navigationBarStyle = SystemBarStyle.dark(0xFF030304.toInt())
        )
        setContent {
            val deepLink by pendingDeepLinkUri.collectAsState()
            BitsajeTheme {
                BitsajeApp(
                    incomingDeepLink = deepLink,
                    onConsumeDeepLink = { pendingDeepLinkUri.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.data?.toString()?.let { pendingDeepLinkUri.value = it }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BitsajeApp(
    incomingDeepLink: String? = null,
    onConsumeDeepLink: () -> Unit = {},
    viewModel: BitsajeViewModel = viewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val contacts by viewModel.contacts.collectAsState()
    val remoteCampaigns by viewModel.remoteCampaigns.collectAsState()
    val history by viewModel.history.collectAsState()
    val selectedIds by viewModel.selectedContactIds.collectAsState()
    val campaignTitle by viewModel.campaignTitle.collectAsState()
    val messageText by viewModel.messageText.collectAsState()
    val simSlots by viewModel.simSlots.collectAsState()
    val selectedSimIndex by viewModel.selectedSimIndex.collectAsState()
    val simStrategy by viewModel.simStrategy.collectAsState()
    val phoneFormatMode by viewModel.phoneFormatMode.collectAsState()
    val intervalMs by viewModel.intervalMs.collectAsState()
    val autoCleanEvery200 by viewModel.autoCleanEvery200.collectAsState()
    val sentSinceLastClean by viewModel.sentSinceLastClean.collectAsState()
    val totalAutoCleans by viewModel.totalAutoCleans.collectAsState()
    val pairingCode by viewModel.pairingCode.collectAsState()
    val remoteRelayUrl by viewModel.remoteRelayUrl.collectAsState()
    val isCloudRelayActive by viewModel.isCloudRelayActive.collectAsState()
    val dispatchProgress by viewModel.dispatchProgress.collectAsState()
    val hasSmsPermission by viewModel.hasSmsPermission.collectAsState()
    val hasPhoneStatePermission by viewModel.hasPhoneStatePermission.collectAsState()
    val activeTab by viewModel.activeTab.collectAsState()
    val webPadServerState by viewModel.webPadServerState.collectAsState()
    val importBannerMessage by viewModel.importBannerMessage.collectAsState()

    var showRationaleDialog by remember { mutableStateOf(false) }
    var showOpenSettingsDialog by remember { mutableStateOf(false) }

    LaunchedEffect(incomingDeepLink) {
        if (!incomingDeepLink.isNullOrBlank()) {
            viewModel.importQrOrSyncLink(incomingDeepLink)
            onConsumeDeepLink()
        }
    }

    fun openAppDetailsSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun checkSmsPermissionNow(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.SEND_SMS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun refreshPermissions() {
        val smsGranted = checkSmsPermissionNow()
        val phoneGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        viewModel.updatePermissionStates(smsGranted, phoneGranted)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        refreshPermissions()
        val smsDenied = results[Manifest.permission.SEND_SMS] == false
        val activity = context as? ComponentActivity
        if (smsDenied && activity != null) {
            val canAskAgain = ActivityCompat.shouldShowRequestPermissionRationale(
                activity,
                Manifest.permission.SEND_SMS
            )
            if (!canAskAgain) {
                showOpenSettingsDialog = true
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshPermissions()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    ObsidianMarbleBackdrop(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                Column {
                    TopAppBar(
                        title = {
                            Column {
                                Text(
                                    text = "BITSAJE",
                                    fontWeight = FontWeight.ExtraBold,
                                    fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                                    fontSize = 21.sp,
                                    letterSpacing = 1.sp,
                                    color = AlabasterBright
                                )
                                Text(
                                    text = "powered by Greyhound Boost",
                                    fontSize = 11.sp,
                                    fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                                    color = AshMuted
                                )
                            }
                        },
                        actions = {
                            GreyhoundCornerBadge(
                                isRunning = dispatchProgress.isSending || webPadServerState.isRunning || isCloudRelayActive,
                                modifier = Modifier.padding(end = 10.dp)
                            )
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = ObsidianVoid.copy(alpha = 0.94f)
                        )
                    )
                    HorizontalDivider(color = SilverHairline)
                }
            },
            bottomBar = {
                Column {
                    HorizontalDivider(color = SilverHairline)
                    NavigationBar(containerColor = ObsidianMarble) {
                        NavigationBarItem(
                            selected = activeTab == AppTab.CAMPANA,
                            onClick = { viewModel.selectTab(AppTab.CAMPANA) },
                            icon = { Icon(Icons.Rounded.Bolt, contentDescription = null) },
                            label = { Text("Campaña") },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = ObsidianVoid,
                                selectedTextColor = AlabasterBright,
                                unselectedIconColor = AshMuted,
                                unselectedTextColor = AshMuted,
                                indicatorColor = AlabasterPrimary
                            )
                        )
                        NavigationBarItem(
                            selected = activeTab == AppTab.WEBPAD,
                            onClick = { viewModel.selectTab(AppTab.WEBPAD) },
                            icon = { Icon(Icons.Rounded.UploadFile, contentDescription = null) },
                            label = { Text("Web Pad") },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = ObsidianVoid,
                                selectedTextColor = AlabasterBright,
                                unselectedIconColor = AshMuted,
                                unselectedTextColor = AshMuted,
                                indicatorColor = AlabasterPrimary
                            )
                        )
                        NavigationBarItem(
                            selected = activeTab == AppTab.HISTORIAL,
                            onClick = { viewModel.selectTab(AppTab.HISTORIAL) },
                            icon = { Icon(Icons.Rounded.History, contentDescription = null) },
                            label = { Text("Historial") },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = ObsidianVoid,
                                selectedTextColor = AlabasterBright,
                                unselectedIconColor = AshMuted,
                                unselectedTextColor = AshMuted,
                                indicatorColor = AlabasterPrimary
                            )
                        )
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when (activeTab) {
                    AppTab.CAMPANA -> CampaignScreen(
                        contacts = contacts,
                        selectedIds = selectedIds,
                        campaignTitle = campaignTitle,
                        messageText = messageText,
                        simSlots = simSlots,
                        selectedSimIndex = selectedSimIndex,
                        simStrategy = simStrategy,
                        phoneFormatMode = phoneFormatMode,
                        intervalMs = intervalMs,
                        autoCleanEvery200 = autoCleanEvery200,
                        sentSinceLastClean = sentSinceLastClean,
                        totalAutoCleans = totalAutoCleans,
                        dispatchProgress = dispatchProgress,
                        hasSmsPermission = hasSmsPermission,
                        hasPhoneStatePermission = hasPhoneStatePermission,
                        onTitleChange = viewModel::updateCampaignTitle,
                        onMessageChange = viewModel::updateMessageText,
                        onApplyTemplate = viewModel::applyTemplate,
                        onSelectSimIndex = viewModel::selectSimIndex,
                        onSimStrategyChange = viewModel::setSimStrategy,
                        onPhoneFormatModeChange = viewModel::setPhoneFormatMode,
                        onIntervalChange = viewModel::setIntervalMs,
                        onAutoCleanChange = viewModel::setAutoCleanEvery200,
                        onManualPurgeNow = viewModel::purgeMessagesNow,
                        onToggleContact = viewModel::toggleContactSelection,
                        onToggleSelectAll = viewModel::toggleSelectAll,
                        onRequestSmsPermission = { showRationaleDialog = true },
                        onOpenAppSettings = { openAppDetailsSettings() },
                        onRequestPhoneStatePermission = {
                            permissionLauncher.launch(arrayOf(Manifest.permission.READ_PHONE_STATE))
                        },
                        onNavigateToWebPad = { viewModel.selectTab(AppTab.WEBPAD) },
                        onConfirmStartCampaign = {
                            if (!checkSmsPermissionNow()) {
                                refreshPermissions()
                                showOpenSettingsDialog = true
                            } else {
                                viewModel.startMassCampaign {
                                    viewModel.selectTab(AppTab.HISTORIAL)
                                }
                            }
                        },
                        onStopCampaign = viewModel::stopMassCampaign
                    )

                    AppTab.WEBPAD -> WebPadScreen(
                        contacts = contacts,
                        remoteCampaigns = remoteCampaigns,
                        phoneFormatMode = phoneFormatMode,
                        serverState = webPadServerState,
                        pairingCode = pairingCode,
                        remoteRelayUrl = remoteRelayUrl,
                        isCloudRelayActive = isCloudRelayActive,
                        importBannerMessage = importBannerMessage,
                        onDismissBanner = viewModel::dismissImportBanner,
                        onToggleWebPadServer = viewModel::toggleWebPadServer,
                        onSaveRemoteRelayConfig = viewModel::saveRemoteRelayConfig,
                        onToggleCloudRelay = viewModel::toggleCloudRelayPolling,
                        onImportBulkContacts = viewModel::importBulkContacts,
                        onImportQrSyncLink = viewModel::importQrOrSyncLink,
                        onLoadCampaign = viewModel::loadCampaignIntoComposer,
                        onActivateRemoteCampaign = viewModel::activateRemoteCampaign,
                        onDeleteRemoteCampaign = viewModel::deleteRemoteCampaign,
                        onSaveContact = viewModel::saveContact,
                        onDeleteContact = viewModel::deleteContact,
                        onClearAllContacts = viewModel::clearAllContacts
                    )

                    AppTab.HISTORIAL -> HistoryScreen(
                        history = history,
                        onClearHistory = viewModel::clearHistory
                    )
                }
            }
        }
    }

    if (showRationaleDialog) {
        AlertDialog(
            onDismissRequest = { showRationaleDialog = false },
            containerColor = ObsidianSurface,
            titleContentColor = AlabasterBright,
            textContentColor = IvoryText,
            title = {
                Text("Permiso necesario para enviar SMS", fontWeight = FontWeight.Bold)
            },
            text = {
                Column {
                    Text(
                        "Bitsaje despacha tus campañas directamente desde tus tarjetas SIM sin servidores externos. Android requiere autorización de SMS."
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "Si instalaste el APK manualmente, entra a Ajustes de la app > menú ⋮ > Permitir ajustes restringidos > Permisos > SMS.",
                        color = AshMuted,
                        fontSize = 12.sp
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRationaleDialog = false
                        permissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.SEND_SMS,
                                Manifest.permission.READ_PHONE_STATE
                            )
                        )
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AlabasterPrimary,
                        contentColor = ObsidianVoid
                    )
                ) {
                    Text("Autorizar ahora", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showRationaleDialog = false
                        openAppDetailsSettings()
                    }
                ) {
                    Text("Abrir Ajustes", color = AlabasterBright)
                }
            }
        )
    }

    if (showOpenSettingsDialog) {
        AlertDialog(
            onDismissRequest = { showOpenSettingsDialog = false },
            containerColor = ObsidianSurface,
            titleContentColor = AlabasterBright,
            textContentColor = IvoryText,
            title = { Text("Permiso SMS bloqueado en Ajustes", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Android bloqueó SEND_SMS (Ajustes restringidos). Abre Ajustes de la app > menú ⋮ (arriba derecha) > Permitir ajustes restringidos y activa Permisos > SMS."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showOpenSettingsDialog = false
                        openAppDetailsSettings()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AlabasterPrimary,
                        contentColor = ObsidianVoid
                    )
                ) {
                    Text("Abrir Ajustes de la app", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showOpenSettingsDialog = false }) {
                    Text("Cerrar", color = AshMuted)
                }
            }
        )
    }
}
