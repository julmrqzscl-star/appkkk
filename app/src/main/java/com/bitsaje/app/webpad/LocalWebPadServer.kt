package com.bitsaje.app.webpad

import com.bitsaje.app.data.BitsajeRepository
import com.bitsaje.app.data.ContactListParser
import com.bitsaje.app.model.CampaignDispatchProgress
import com.bitsaje.app.model.RemoteCampaign
import com.bitsaje.app.model.TeamContact
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket

data class WebPadServerState(
    val isRunning: Boolean = false,
    val url: String = "",
    val lastSyncMessage: String = ""
)

interface WebPadControlCallbacks {
    fun currentProgressSnapshot(): CampaignDispatchProgress
    fun activateCampaignRemotely(campaign: RemoteCampaign, attachedContacts: List<TeamContact>?): Boolean
    fun activateCampaignByIdRemotely(campaignId: String): Boolean
    fun stopCampaignRemotely()
    fun triggerManualCleanupRemotely()
}

class LocalWebPadServer(
    private val repository: BitsajeRepository,
    private val callbacks: WebPadControlCallbacks
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _state = MutableStateFlow(WebPadServerState())
    val state: StateFlow<WebPadServerState> = _state.asStateFlow()

    companion object {
        const val PORT = 8765
    }

    fun start() {
        if (_state.value.isRunning) return

        acceptJob = scope.launch {
            try {
                val socket = ServerSocket(PORT)
                serverSocket = socket
                val ip = findLocalIpv4Address() ?: "127.0.0.1"
                _state.value = WebPadServerState(
                    isRunning = true,
                    url = "http://$ip:$PORT",
                    lastSyncMessage = "Host Wi-Fi activo para contactos, QR y campañas remotas"
                )

                while (isActive && !socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    launch { handleClient(client) }
                }
            } catch (e: Exception) {
                _state.value = WebPadServerState(
                    isRunning = false,
                    url = "",
                    lastSyncMessage = "No se pudo iniciar Web Pad: ${e.localizedMessage ?: "error de red"}"
                )
            }
        }
    }

    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptJob?.cancel()
        acceptJob = null
        _state.value = WebPadServerState(isRunning = false, url = "", lastSyncMessage = "Web Pad detenido")
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { client ->
            client.soTimeout = 6_000
            val input = BufferedInputStream(client.getInputStream())
            val headerBytes = ByteArrayOutputStream()
            var prev4 = 0
            while (true) {
                val b = input.read()
                if (b == -1) break
                headerBytes.write(b)
                prev4 = (prev4 shl 8) or (b and 0xFF)
                if (prev4 == 0x0D0A0D0A) break
                if (headerBytes.size() > 32_768) break
            }

            val headerText = headerBytes.toString(Charsets.UTF_8.name())
            val lines = headerText.split("\r\n")
            val requestLine = lines.firstOrNull().orEmpty()
            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0).orEmpty().uppercase()
            val path = parts.getOrNull(1).orEmpty().substringBefore("?")

            val contentLength = lines
                .firstOrNull { it.lowercase().startsWith("content-length:") }
                ?.substringAfter(":")
                ?.trim()
                ?.toIntOrNull()
                ?: 0

            val body = if (contentLength > 0 && contentLength <= 2_000_000) {
                val buf = ByteArray(contentLength)
                var readTotal = 0
                while (readTotal < contentLength) {
                    val count = input.read(buf, readTotal, contentLength - readTotal)
                    if (count == -1) break
                    readTotal += count
                }
                String(buf, 0, readTotal, Charsets.UTF_8)
            } else {
                ""
            }

            when {
                method == "OPTIONS" -> {
                    writeHttpResponse(client, 204, "text/plain", "")
                }
                method == "GET" && path == "/api/status" -> {
                    val progress = callbacks.currentProgressSnapshot()
                    val contactsCount = repository.contactsFlow.first().size
                    val campaignsCount = repository.remoteCampaignsFlow.first().size
                    val sentClean = repository.sentSinceLastCleanFlow.first()
                    val totalCleans = repository.totalAutoCleansFlow.first()
                    val payload = buildString {
                        append("{")
                        append(""""app":"Bitsaje","brand":"Greyhound Boost","status":"online",""")
                        append(""""isSending":${progress.isSending},""")
                        append(""""completed":${progress.completed},""")
                        append(""""total":${progress.total},""")
                        append(""""sentCount":${progress.sentCount},""")
                        append(""""activeSimLabel":${json.encodeToString(progress.activeSimLabel)},""")
                        append(""""currentCampaignTitle":${json.encodeToString(progress.currentCampaignTitle)},""")
                        append(""""contactsCount":$contactsCount,""")
                        append(""""campaignsCount":$campaignsCount,""")
                        append(""""sentSinceLastClean":$sentClean,""")
                        append(""""autoCleanThreshold":${BitsajeRepository.AUTO_CLEAN_THRESHOLD},""")
                        append(""""totalAutoCleans":$totalCleans""")
                        append("}")
                    }
                    writeHttpResponse(client, 200, "application/json", payload)
                }
                method == "GET" && path == "/api/contacts" -> {
                    val list = repository.contactsFlow.first()
                    writeHttpResponse(client, 200, "application/json", json.encodeToString(list))
                }
                method == "POST" && path == "/api/contacts" -> {
                    val parsed = ContactListParser.parseBulkInput(body)
                    val replaceAll = extractReplaceFlag(body)
                    val added = repository.mergeImportedContacts(parsed, replaceAll = replaceAll)
                    _state.value = _state.value.copy(
                        lastSyncMessage = "Sincronizados ${parsed.size} contacto(s) ($added nuevos) desde Web Pad Wi-Fi"
                    )
                    writeHttpResponse(
                        client,
                        200,
                        "application/json",
                        """{"parsed":${parsed.size},"added":$added}"""
                    )
                }
                method == "GET" && path == "/api/campaigns" -> {
                    val campaigns = repository.remoteCampaignsFlow.first()
                    writeHttpResponse(client, 200, "application/json", json.encodeToString(campaigns))
                }
                method == "POST" && (path == "/api/campaigns" || path == "/api/campaigns/activate" || path == "/api/campaigns/start") -> {
                    val forceActivate = path == "/api/campaigns/activate" || path == "/api/campaigns/start"
                    val (campaigns, attachedContacts) = ContactListParser.parseCampaignPayload(body)
                    if (attachedContacts.isNotEmpty()) {
                        repository.mergeImportedContacts(attachedContacts, replaceAll = false)
                    }
                    if (campaigns.isNotEmpty()) {
                        repository.upsertRemoteCampaigns(campaigns)
                        val target = campaigns.first()
                        val shouldStart = forceActivate || target.autoStart
                        val activated = if (shouldStart) {
                            callbacks.activateCampaignRemotely(target, attachedContacts.takeIf { it.isNotEmpty() })
                        } else {
                            false
                        }
                        _state.value = _state.value.copy(
                            lastSyncMessage = if (activated) {
                                "Campaña remota '${target.title}' activada por Wi-Fi"
                            } else {
                                "Campaña '${target.title}' recibida en Web Pad"
                            }
                        )
                        writeHttpResponse(
                            client,
                            200,
                            "application/json",
                            """{"saved":${campaigns.size},"activated":$activated,"campaignId":${json.encodeToString(target.id)}}"""
                        )
                    } else if (forceActivate) {
                        val campaignId = extractStringField(body, "campaignId")
                            ?: extractStringField(body, "id")
                            ?: ""
                        val activated = if (campaignId.isNotBlank()) {
                            callbacks.activateCampaignByIdRemotely(campaignId)
                        } else {
                            false
                        }
                        writeHttpResponse(
                            client,
                            200,
                            "application/json",
                            """{"activated":$activated,"campaignId":${json.encodeToString(campaignId)}}"""
                        )
                    } else {
                        writeHttpResponse(client, 400, "application/json", """{"error":"Campaña inválida o sin mensaje"}""")
                    }
                }
                method == "POST" && path == "/api/campaigns/stop" -> {
                    callbacks.stopCampaignRemotely()
                    _state.value = _state.value.copy(lastSyncMessage = "Campaña detenida remotamente desde Web Pad")
                    writeHttpResponse(client, 200, "application/json", """{"stopped":true}""")
                }
                method == "POST" && path == "/api/cleanup" -> {
                    callbacks.triggerManualCleanupRemotely()
                    _state.value = _state.value.copy(lastSyncMessage = "Limpieza de mensajes ejecutada remotamente")
                    writeHttpResponse(client, 200, "application/json", """{"cleaned":true}""")
                }
                else -> {
                    writeHttpResponse(client, 200, "text/html; charset=utf-8", buildEmbeddedHtml())
                }
            }
        }
    }

    private fun writeHttpResponse(
        client: Socket,
        code: Int,
        contentType: String,
        body: String
    ) {
        val statusText = when (code) {
            200 -> "OK"
            204 -> "No Content"
            400 -> "Bad Request"
            else -> "OK"
        }
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 $code $statusText\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${bodyBytes.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
            append("Access-Control-Allow-Headers: Content-Type\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(Charsets.UTF_8)

        val out = client.getOutputStream()
        out.write(headers)
        out.write(bodyBytes)
        out.flush()
    }

    private fun extractReplaceFlag(body: String): Boolean {
        val trimmed = body.trimStart()
        if (!trimmed.startsWith("{")) return false
        val obj = runCatching { Json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
            ?: return false
        return (obj["replace"] as? JsonPrimitive)?.booleanOrNull == true ||
            (obj["replaceAll"] as? JsonPrimitive)?.booleanOrNull == true
    }

    private fun extractStringField(body: String, key: String): String? {
        val trimmed = body.trimStart()
        if (!trimmed.startsWith("{")) return null
        val obj = runCatching { Json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
            ?: return null
        return (obj[key] as? JsonPrimitive)?.contentOrNull
    }

    private fun findLocalIpv4Address(): String? {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            val candidates = mutableListOf<Pair<Int, String>>()

            for (intf in interfaces) {
                if (!intf.isUp || intf.isLoopback) continue
                val name = intf.name.lowercase()
                val priority = when {
                    name.startsWith("wlan") || name.startsWith("wifi") || name.startsWith("ap") -> 0
                    name.startsWith("eth") || name.startsWith("en") -> 1
                    name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("tun") || name.startsWith("ppp") -> 3
                    else -> 2
                }
                for (addr in intf.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        addr.hostAddress?.let { ip -> candidates.add(priority to ip) }
                    }
                }
            }

            candidates.minByOrNull { it.first }?.second
        }.getOrNull()
    }

    private fun buildEmbeddedHtml(): String {
        return """
            <!doctype html>
            <html lang="es">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1" />
              <title>Bitsaje · Web Pad Wi-Fi</title>
              <style>
                body { margin:0; background:#030304; color:#f5f4f0; font-family:system-ui,sans-serif; padding:24px; }
                .card { max-width:720px; margin:0 auto 18px; background:#0e1014; border:1px solid rgba(255,255,255,.22); border-radius:16px; padding:24px; }
                h1, h2 { margin:0 0 4px; color:#ffffff; letter-spacing:.08em; text-transform:uppercase; }
                h1 { font-size:20px; }
                h2 { font-size:15px; margin-bottom:10px; }
                .sub { color:#9498a1; font-size:13px; margin-bottom:16px; }
                input[type=text], textarea { width:100%; background:#050608; color:#f5f4f0; border:1px solid rgba(255,255,255,.18); border-radius:10px; padding:10px 12px; font-family:monospace; box-sizing:border-box; margin-bottom:10px; }
                textarea { min-height:120px; }
                .row { display:flex; gap:10px; margin-top:8px; flex-wrap:wrap; align-items:center; }
                button { background:#f5f4f0; color:#030304; border:0; border-radius:10px; padding:11px 16px; font-weight:800; cursor:pointer; }
                button.sec { background:#181b22; color:#ffffff; border:1px solid rgba(255,255,255,.2); }
                input[type=file] { color:#d4d4d8; font-size:13px; }
                #msg, #campMsg { margin-top:12px; font-size:13px; color:#ffffff; font-weight:600; }
              </style>
            </head>
            <body>
              <div class="card">
                <h1>Bitsaje Web Pad</h1>
                <div class="sub">powered by Greyhound Boost · Sube listas (Nombre, 10 dígitos) y activa campañas remotas</div>
                <input id="file" type="file" accept=".csv,.txt,.json" />
                <div style="height:10px"></div>
                <textarea id="list" placeholder="Juan Pérez, 5512345678&#10;Laura Gómez, 5613807315"></textarea>
                <div class="row">
                  <button onclick="sendList()">Subir lista al teléfono</button>
                </div>
                <div id="msg"></div>
              </div>
              <div class="card">
                <h2>Subir y activar campaña remota</h2>
                <input id="campTitle" type="text" value="Campaña Web Pad" placeholder="Título de campaña" />
                <textarea id="campBody" maxlength="160" placeholder="Hola {nombre}, confirmación inmediata..."></textarea>
                <div class="row">
                  <label style="font-size:13px;"><input id="rotSim" type="checkbox" checked /> Rotación Dual SIM</label>
                  <label style="font-size:13px;"><input id="clean200" type="checkbox" checked /> Auto-limpiar cada 200 SMS</label>
                </div>
                <div class="row">
                  <button onclick="pushCampaign(false)">Guardar en teléfono</button>
                  <button onclick="pushCampaign(true)">Activar envío ahora</button>
                  <button class="sec" onclick="stopCampaign()">Detener envío</button>
                </div>
                <div id="campMsg"></div>
              </div>
              <script>
                document.getElementById('file').addEventListener('change', async (e) => {
                  const f = e.target.files[0];
                  if (!f) return;
                  document.getElementById('list').value = await f.text();
                });
                async function sendList() {
                  const text = document.getElementById('list').value;
                  const res = await fetch('/api/contacts', { method:'POST', body:text });
                  const data = await res.json();
                  document.getElementById('msg').innerText = 'Detectados: ' + data.parsed + ' · Nuevos agregados: ' + data.added;
                }
                async function pushCampaign(autoStart) {
                  const payload = {
                    title: document.getElementById('campTitle').value,
                    message: document.getElementById('campBody').value,
                    simStrategy: document.getElementById('rotSim').checked ? 'ROTATING_DUAL_SIM' : 'SINGLE_SIM',
                    autoCleanEvery200: document.getElementById('clean200').checked,
                    autoStart
                  };
                  const res = await fetch(autoStart ? '/api/campaigns/activate' : '/api/campaigns', {
                    method: 'POST',
                    headers: {'Content-Type':'application/json'},
                    body: JSON.stringify(payload)
                  });
                  const data = await res.json();
                  document.getElementById('campMsg').innerText = data.activated
                    ? 'Campaña activada y enviando síncronamente en el teléfono.'
                    : 'Campaña guardada en la cola del teléfono.';
                }
                async function stopCampaign() {
                  await fetch('/api/campaigns/stop', { method:'POST' });
                  document.getElementById('campMsg').innerText = 'Señal de detención enviada.';
                }
              </script>
            </body>
            </html>
        """.trimIndent()
    }
}
