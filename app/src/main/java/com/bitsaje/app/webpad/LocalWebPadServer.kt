package com.bitsaje.app.webpad

import com.bitsaje.app.data.BitsajeRepository
import com.bitsaje.app.data.ContactListParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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

class LocalWebPadServer(
    private val repository: BitsajeRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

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
                    lastSyncMessage = "Servidor Web Pad escuchando en red Wi-Fi"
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
            client.soTimeout = 5_000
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
            val path = parts.getOrNull(1).orEmpty()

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
                    writeHttpResponse(
                        client,
                        200,
                        "application/json",
                        """{"app":"Bitsaje","brand":"Greyhound Boost","status":"online"}"""
                    )
                }
                method == "POST" && path == "/api/contacts" -> {
                    val parsed = ContactListParser.parseBulkInput(body)
                    val replaceAll = body.trimStart().startsWith("{\"replace\":true")
                    val added = repository.mergeImportedContacts(parsed, replaceAll = replaceAll)
                    _state.value = _state.value.copy(
                        lastSyncMessage = "Sincronizados $added contacto(s) desde Web Pad Wi-Fi"
                    )
                    writeHttpResponse(
                        client,
                        200,
                        "application/json",
                        """{"parsed":${parsed.size},"added":$added}"""
                    )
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

    private fun findLocalIpv4Address(): String? {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            for (intf in interfaces) {
                if (!intf.isUp || intf.isLoopback) continue
                for (addr in intf.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        return addr.hostAddress
                    }
                }
            }
            null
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
                .card { max-width:680px; margin:0 auto; background:#0e1014; border:1px solid rgba(255,255,255,.22); box-shadow:0 0 42px -12px rgba(255,255,255,.2); border-radius:16px; padding:24px; }
                h1 { margin:0 0 4px; color:#ffffff; letter-spacing:.14em; font-size:22px; text-transform:uppercase; }
                .sub { color:#9498a1; font-size:13px; margin-bottom:20px; }
                textarea { width:100%; min-height:200px; background:#050608; color:#f5f4f0; border:1px solid rgba(255,255,255,.18); border-radius:10px; padding:12px; font-family:monospace; box-sizing:border-box; }
                .row { display:flex; gap:12px; margin-top:14px; flex-wrap:wrap; align-items:center; }
                button { background:#f5f4f0; color:#030304; border:0; border-radius:10px; padding:12px 18px; font-weight:800; cursor:pointer; }
                input[type=file] { color:#d4d4d8; font-size:13px; }
                #msg { margin-top:14px; font-size:13px; color:#ffffff; font-weight:600; }
              </style>
            </head>
            <body>
              <div class="card">
                <h1>Bitsaje Web Pad</h1>
                <div class="sub">powered by Greyhound Boost · Sube CSV o pega tus listas (Nombre, Rol, 10 dígitos)</div>
                <input id="file" type="file" accept=".csv,.txt,.json" />
                <div style="height:12px"></div>
                <textarea id="list" placeholder="Juan Pérez, Ventas, 5512345678&#10;Laura Gómez, Operaciones, 5613807315"></textarea>
                <div class="row">
                  <button onclick="sendList()">Subir lista al teléfono</button>
                </div>
                <div id="msg"></div>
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
              </script>
            </body>
            </html>
        """.trimIndent()
    }
}
