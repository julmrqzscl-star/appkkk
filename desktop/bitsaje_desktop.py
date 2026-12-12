import base64
import io
import json
import re
import socket
import sys
import threading
import urllib.parse
import urllib.request
import webbrowser
import zlib
from datetime import datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple


DEFAULT_PORT = 8787
AUTO_CLEAN_THRESHOLD = 200


def get_app_dir() -> Path:
    if getattr(sys, "frozen", False):
        return Path(sys.executable).resolve().parent
    return Path(__file__).resolve().parent


def find_greyhound_png() -> Optional[Path]:
    candidates: List[Path] = []
    if hasattr(sys, "_MEIPASS"):
        meipass = Path(getattr(sys, "_MEIPASS"))
        candidates.extend([
            meipass / "assets" / "greyhound_cyborg.png",
            meipass / "assets" / "image_eedc0d1a.png",
            meipass / "greyhound_cyborg.png",
        ])

    script_dir = Path(__file__).resolve().parent
    candidates.extend([
        script_dir / "assets" / "greyhound_cyborg.png",
        script_dir.parent / "assets" / "greyhound_cyborg.png",
        script_dir.parent / "app" / "src" / "main" / "res" / "drawable-nodpi" / "greyhound_cyborg.png",
        script_dir.parent / "public" / "assets" / "aistudio" / "image_eedc0d1a.png",
    ])
    for candidate in candidates:
        if candidate.exists() and candidate.is_file():
            return candidate
    return None


def load_greyhound_b64() -> str:
    png_path = find_greyhound_png()
    if not png_path:
        return ""
    try:
        return base64.b64encode(png_path.read_bytes()).decode("ascii")
    except Exception:
        return ""


DATA_FILE = get_app_dir() / "bitsaje_data.json"
DATA_LOCK = threading.Lock()
GREYHOUND_B64 = load_greyhound_b64()


DEFAULT_CAMPAIGNS = [
    {
        "id": "camp-vip-01",
        "title": "Campaña VIP Octubre",
        "message": "Hola {nombre}, tenemos disponibilidad inmediata. Responde SI para confirmar.",
        "simStrategy": "ROTATING_DUAL_SIM",
        "phoneFormatMode": "NATIONAL_10",
        "intervalMs": 1500,
        "autoCleanEvery200": True,
        "status": "LISTA",
    }
]


def load_state() -> Dict[str, Any]:
    with DATA_LOCK:
        if DATA_FILE.exists():
            try:
                parsed = json.loads(DATA_FILE.read_text(encoding="utf-8"))
                if isinstance(parsed, dict):
                    cleaned = []
                    for c in parsed.get("contacts", []):
                        if isinstance(c, dict) and c.get("phone10"):
                            cleaned.append({
                                "id": str(c.get("id", f"win-{c['phone10']}")),
                                "name": str(c.get("name", f"Contacto {str(c['phone10'])[-4:]}")),
                                "phone10": str(c["phone10"]),
                            })
                    return {
                        "contacts": cleaned,
                        "campaigns": parsed.get("campaigns") or list(DEFAULT_CAMPAIGNS),
                        "history": parsed.get("history", []),
                        "sentSinceLastClean": int(parsed.get("sentSinceLastClean", 0)),
                        "totalAutoCleans": int(parsed.get("totalAutoCleans", 0)),
                    }
            except Exception:
                pass
        return {
            "contacts": [
                {"id": "c1", "name": "Carlos Méndez", "phone10": "5512345678"},
                {"id": "c2", "name": "Laura Ramírez", "phone10": "5613807315"},
                {"id": "c3", "name": "Jorge Hernández", "phone10": "3319283746"},
            ],
            "campaigns": list(DEFAULT_CAMPAIGNS),
            "history": [],
            "sentSinceLastClean": 0,
            "totalAutoCleans": 0,
        }


def save_state(state: Dict[str, Any]) -> None:
    with DATA_LOCK:
        try:
            DATA_FILE.write_text(
                json.dumps(state, indent=2, ensure_ascii=False),
                encoding="utf-8",
            )
        except Exception:
            pass


def encode_sync_token(
    contacts: List[Dict[str, str]],
    campaign: Optional[Dict[str, Any]] = None,
    auto_start: bool = False,
    pairing_code: str = "BTSJ-8421",
) -> str:
    payload: Dict[str, Any] = {
        "v": 2,
        "contacts": [[c.get("name", ""), c.get("phone10", "")] for c in contacts[:100]],
        "pairingCode": pairing_code,
    }
    if campaign:
        payload["campaign"] = {
            "id": campaign.get("id", "camp-qr"),
            "title": campaign.get("title", "Campaña QR"),
            "message": campaign.get("message", ""),
            "simStrategy": campaign.get("simStrategy", "ROTATING_DUAL_SIM"),
            "phoneFormatMode": campaign.get("phoneFormatMode", "NATIONAL_10"),
            "intervalMs": int(campaign.get("intervalMs", 1500)),
            "autoCleanEvery200": bool(campaign.get("autoCleanEvery200", True)),
            "autoStart": bool(auto_start),
        }
    raw = json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    compressed = zlib.compress(raw, level=9)
    return base64.urlsafe_b64encode(compressed).decode("ascii").rstrip("=")


def render_qr_svg(target_url: str) -> str:
    try:
        import qrcode
        import qrcode.image.svg as qsvg

        qr = qrcode.QRCode(border=2, box_size=7)
        qr.add_data(target_url)
        qr.make(fit=True)
        img = qr.make_image(image_factory=qsvg.SvgPathImage)
        buf = io.BytesIO()
        img.save(buf)
        svg = buf.getvalue().decode("utf-8")
        return svg.replace('fill="#000000"', 'fill="#F5F4F0"').replace("fill:#000000", "fill:#F5F4F0")
    except Exception:
        return ""


def normalize_mexico_10(raw_phone: str) -> Optional[str]:
    digits = re.sub(r"\D", "", raw_phone or "")
    if len(digits) == 10:
        return digits
    if len(digits) == 12 and digits.startswith("52"):
        return digits[2:]
    if len(digits) == 13 and digits.startswith("521"):
        return digits[3:]
    if len(digits) > 10:
        return digits[-10:]
    return None


def parse_bulk_contacts(raw_text: str) -> Tuple[List[Dict[str, str]], int, int]:
    trimmed = (raw_text or "").strip()
    if not trimmed:
        return [], 0, 0

    candidates: List[Tuple[str, str]] = []
    rejected = 0

    if trimmed.startswith("[") or trimmed.startswith("{"):
        try:
            payload = json.loads(trimmed)
            items = payload if isinstance(payload, list) else payload.get("contacts", [])
            if isinstance(items, list):
                for item in items:
                    if isinstance(item, dict):
                        phone = str(
                            item.get("phone10")
                            or item.get("phone")
                            or item.get("telefono")
                            or item.get("numero")
                            or item.get("celular")
                            or ""
                        )
                        name = str(item.get("name") or item.get("nombre") or "").strip()
                        if phone:
                            candidates.append((name, phone))
                        else:
                            rejected += 1
        except Exception:
            pass

    if not candidates:
        for idx, raw_line in enumerate(trimmed.splitlines()):
            line = raw_line.strip()
            if not line or line.startswith("#"):
                continue
            if idx == 0 and re.search(r"(nombre|name)", line, re.I) and re.search(r"(tel|cel|num|phone)", line, re.I):
                continue
            delimiter = ";" if ";" in line else ("\t" if "\t" in line else ",")
            cols = [c.strip().strip("\"'") for c in line.split(delimiter) if c.strip()]
            phone_col = ""
            name_col = ""
            for col in cols:
                cand = normalize_mexico_10(col)
                if not phone_col and cand and re.search(r"\d", col):
                    phone_col = cand
                elif not name_col and col:
                    name_col = col
            if not phone_col:
                fallback = normalize_mexico_10(line)
                if fallback:
                    phone_col = fallback
            if phone_col:
                candidates.append((name_col, phone_col))
            else:
                rejected += 1

    seen = set()
    valid: List[Dict[str, str]] = []
    duplicates = 0
    for i, (name, phone_raw) in enumerate(candidates):
        phone10 = normalize_mexico_10(phone_raw)
        if not phone10:
            rejected += 1
            continue
        if phone10 in seen:
            duplicates += 1
            continue
        seen.add(phone10)
        valid.append({
            "id": f"win-{phone10}-{i}-{int(datetime.now().timestamp())}",
            "name": (name or f"Contacto {phone10[-4:]}")[:80],
            "phone10": phone10,
        })
    return valid, duplicates, rejected


def get_lan_urls(port: int) -> List[str]:
    urls: List[str] = []
    try:
        hostname = socket.gethostname()
        for info in socket.getaddrinfo(hostname, None, socket.AF_INET):
            ip = info[4][0]
            if ip and not ip.startswith("127.") and ip not in urls:
                urls.append(f"http://{ip}:{port}")
    except Exception:
        pass
    if not urls:
        try:
            s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            s.connect(("8.8.8.8", 80))
            ip = s.getsockname()[0]
            s.close()
            if ip and not ip.startswith("127."):
                urls.append(f"http://{ip}:{port}")
        except Exception:
            pass
    return urls


def render_desktop_html(port: int) -> str:
    lan_urls = get_lan_urls(port)
    lan_label = lan_urls[0] if lan_urls else f"http://127.0.0.1:{port}"
    img_html = (
        f'<img class="runner-img" src="data:image/png;base64,{GREYHOUND_B64}" alt="Galgo Cyborg Greyhound Boost" />'
        if GREYHOUND_B64
        else '<div style="font-weight:800;font-style:italic;font-size:1.1rem;">GREYHOUND BOOST</div>'
    )

    return f"""<!DOCTYPE html>
<html lang="es">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>Bitsaje · Greyhound Boost</title>
  <link rel="preconnect" href="https://fonts.googleapis.com" />
  <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin />
  <link href="https://fonts.googleapis.com/css2?family=Archivo:ital,wght@0,500;0,700;1,800&family=JetBrains+Mono:wght@500;700&display=swap" rel="stylesheet" />
  <style>
    :root {{
      --bg: #030304;
      --surface: #08090B;
      --surface2: #111317;
      --text: #F5F4F0;
      --muted: #9498A1;
      --border: rgba(255, 255, 255, 0.14);
    }}
    * {{ box-sizing: border-box; }}
    html, body {{
      margin: 0;
      padding: 0;
      background: var(--bg);
      color: var(--text);
      font-family: 'Archivo', system-ui, -apple-system, Segoe UI, sans-serif;
      -webkit-font-smoothing: antialiased;
    }}
    .shell {{
      max-width: 1180px;
      margin: 0 auto;
      padding: 18px 24px 42px;
    }}
    .topbar {{
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 20px;
      border-bottom: 1px solid var(--border);
      padding-bottom: 14px;
    }}
    .brand-italic {{
      font-family: 'Archivo', sans-serif;
      font-style: italic;
      font-weight: 800;
      letter-spacing: -0.02em;
    }}
    .kicker {{
      font-size: 11px;
      letter-spacing: 0.15em;
      text-transform: uppercase;
      color: var(--muted);
    }}
    .nav {{
      display: flex;
      gap: 22px;
    }}
    .nav button {{
      background: none;
      border: none;
      border-bottom: 2px solid transparent;
      color: var(--muted);
      font-family: inherit;
      font-size: 13px;
      font-weight: 600;
      padding: 8px 2px;
      cursor: pointer;
    }}
    .nav button.active {{
      color: #FFFFFF;
      border-bottom-color: #FFFFFF;
    }}

    .corner-greyhound {{
      position: relative;
      width: 240px;
      height: 68px;
      overflow: hidden;
      display: flex;
      align-items: center;
      justify-content: flex-end;
      cursor: pointer;
      flex-shrink: 0;
    }}
    .stage-halo {{
      position: absolute;
      right: 8%;
      left: 16%;
      bottom: 6px;
      height: 26px;
      border-radius: 9999px;
      background: rgba(255, 255, 255, 0.16);
      filter: blur(18px);
      pointer-events: none;
    }}
    .runner-sweep {{
      position: relative;
      z-index: 2;
      display: flex;
      align-items: center;
      justify-content: flex-end;
    }}
    .runner-img {{
      height: 54px;
      width: auto;
      object-fit: contain;
      filter: drop-shadow(0 10px 18px rgba(0, 0, 0, 0.92));
    }}
    .corner-greyhound.running .runner-sweep {{
      animation: gbSweep 1.65s linear infinite;
    }}
    .corner-greyhound.running .runner-img {{
      animation: gbGallop 0.38s cubic-bezier(0.38, 0.05, 0.62, 0.95) infinite;
    }}
    .stage-line {{
      position: absolute;
      left: 0;
      right: 0;
      bottom: 6px;
      height: 1px;
      background: linear-gradient(90deg, transparent, rgba(255, 255, 255, 0.35), rgba(255,255,255,0.1));
    }}
    @keyframes gbGallop {{
      0%   {{ transform: translateY(1.5px) rotate(-1.5deg) scaleX(0.97) scaleY(1.02); }}
      28%  {{ transform: translateY(-6px) rotate(-3.2deg) scaleX(1.06) scaleY(0.95); }}
      56%  {{ transform: translateY(1px) rotate(2.2deg) scaleX(0.96) scaleY(1.03); }}
      100% {{ transform: translateY(1.5px) rotate(-1.5deg) scaleX(0.97) scaleY(1.02); }}
    }}
    @keyframes gbSweep {{
      0%   {{ transform: translateX(-24%); opacity: 0.35; }}
      20%  {{ opacity: 1; }}
      82%  {{ opacity: 1; }}
      100% {{ transform: translateX(10%); opacity: 0.35; }}
    }}

    .tab-panel {{ display: none; padding-top: 20px; }}
    .tab-panel.active {{ display: block; }}

    .grid-2 {{
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: 24px;
    }}
    @media (max-width: 900px) {{
      .grid-2 {{ grid-template-columns: 1fr; }}
    }}
    .card {{
      background: var(--surface);
      border: 1px solid var(--border);
      border-radius: 16px;
      padding: 22px;
    }}
    .btn {{
      display: inline-flex;
      align-items: center;
      justify-content: center;
      gap: 8px;
      border-radius: 10px;
      padding: 10px 16px;
      font-family: inherit;
      font-size: 12px;
      font-weight: 700;
      cursor: pointer;
      white-space: nowrap;
      border: 1px solid var(--border);
      background: var(--surface2);
      color: #FFFFFF;
    }}
    .btn:hover {{ background: #191C22; }}
    .btn-primary {{
      background: #F5F4F0;
      color: #030304;
      border: none;
      font-weight: 800;
    }}
    .btn-primary:hover {{ background: #FFFFFF; }}
    .btn-danger {{
      color: #FCA5A5;
      border-color: rgba(248, 113, 113, 0.3);
    }}
    input[type="text"], textarea, select {{
      width: 100%;
      background: #040507;
      color: var(--text);
      border: 1px solid var(--border);
      border-radius: 10px;
      padding: 10px 12px;
      font-family: 'JetBrains Mono', monospace;
      font-size: 12px;
      outline: none;
    }}
    input[type="text"]:focus, textarea:focus {{
      border-color: #FFFFFF;
    }}
    table {{
      width: 100%;
      border-collapse: collapse;
      font-size: 12px;
    }}
    th, td {{
      padding: 9px 8px;
      border-bottom: 1px solid rgba(255, 255, 255, 0.08);
      text-align: left;
    }}
    th {{ color: var(--muted); font-weight: 600; }}
    .mono {{ font-family: 'JetBrains Mono', monospace; }}
    .muted {{ color: var(--muted); font-size: 12px; }}
    .row {{ display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap; }}
    .divider {{ border-top: 1px solid rgba(255, 255, 255, 0.1); margin: 14px 0; }}
    .status-line {{
      margin-top: 10px;
      padding: 10px 12px;
      border-radius: 10px;
      background: #0D0F14;
      border: 1px solid var(--border);
      font-size: 12px;
      color: #E4E4E7;
      display: none;
    }}
  </style>
</head>
<body>
  <div class="shell">
    <header class="topbar">
      <div>
        <div class="brand-italic kicker">Bitsaje · Greyhound Boost</div>
        <div class="brand-italic" style="font-size: 26px; color: #FFFFFF;">BITSAJE</div>
      </div>

      <nav class="nav">
        <button type="button" class="active" onclick="switchTab('webpad', this)">Web Pad</button>
        <button type="button" onclick="switchTab('campana', this)">Campaña Dual SIM</button>
        <button type="button" onclick="switchTab('guia', this)">Vincular &amp; Wi-Fi</button>
      </nav>

      <div id="greyhoundStage" class="corner-greyhound running" onclick="toggleRunner()" title="Clic para pausar o correr">
        <div class="stage-halo"></div>
        <div class="runner-sweep">{img_html}</div>
        <div class="stage-line"></div>
      </div>
    </header>

    <!-- TAB 1: WEB PAD -->
    <section id="tab-webpad" class="tab-panel active">
      <div class="grid-2">
        <div class="card">
          <div class="row">
            <h2 style="margin:0; font-size:15px;">Archivo o lista directa</h2>
            <div>
              <input type="file" id="csvFile" accept=".csv,.txt,.json" style="display:none;" onchange="handleFile(this)" />
              <button type="button" class="btn" onclick="document.getElementById('csvFile').click()">Elegir .csv / .txt</button>
            </div>
          </div>

          <textarea id="rawInput" rows="7" style="margin-top:12px;" placeholder="Nombre, 5613807315&#10;O pega números de 10 dígitos uno por línea...">Carlos Méndez, 5512345678
Laura Ramírez, +52 56 1380 7315
Jorge Hernández, 3319283746
Sofía Castro, 8114567890</textarea>

          <div class="row" style="margin-top:10px;">
            <span id="previewMeta" class="muted mono">0 válidos</span>
            <label style="font-size:12px; display:flex; align-items:center; gap:6px; cursor:pointer;">
              <input type="checkbox" id="replaceAll" /> Reemplazar lista actual
            </label>
          </div>

          <div class="row" style="margin-top:12px;">
            <button type="button" class="btn btn-primary" style="flex:1;" onclick="applyContacts()">Guardar en Host Local</button>
            <button type="button" class="btn" onclick="exportCsv()">Exportar CSV</button>
            <button type="button" class="btn" onclick="copyJson()">Copiar JSON</button>
          </div>

          <div class="divider"></div>
          <div class="row" style="margin-bottom:8px;">
            <span style="font-size:12px; font-weight:700;">Vincular teléfono Android (:8765)</span>
            <span class="muted mono">{lan_label}</span>
          </div>
          <div class="row">
            <input type="text" id="phoneUrl" value="http://192.168.1.75:8765" style="flex:1;" placeholder="192.168.1.75" />
            <button type="button" class="btn btn-primary" onclick="pushToPhone()">Vincular y enviar</button>
          </div>
          <div id="wpStatus" class="status-line"></div>
        </div>

        <div class="card">
          <div class="row" style="border-bottom: 1px solid rgba(255,255,255,0.1); padding-bottom: 12px;">
            <h2 style="margin:0; font-size:15px;">Lista guardada (<span id="savedCount">0</span>)</h2>
            <button type="button" class="btn btn-danger" onclick="clearContacts()">Vaciar</button>
          </div>
          <div style="max-height: 390px; overflow-y: auto; margin-top: 8px;">
            <table>
              <thead>
                <tr><th>Nombre</th><th>Número</th><th></th></tr>
              </thead>
              <tbody id="contactsBody"></tbody>
            </table>
          </div>
        </div>
      </div>

      <div class="grid-2" style="margin-top: 22px;">
        <div class="card">
          <div class="row" style="margin-bottom: 10px;">
            <h2 style="margin:0; font-size:15px;">Subir campaña y activar remoto</h2>
            <span class="muted mono" id="androidTelemetry">Android: listo</span>
          </div>
          <label class="muted">Nombre de campaña</label>
          <input type="text" id="wpCampTitle" value="Campaña Remota Web Pad" style="margin:4px 0 10px;" />
          <label class="muted">Mensaje SMS (máx. 160)</label>
          <textarea id="wpCampMsg" rows="3" maxlength="160" style="margin:4px 0 10px;">Hola {{nombre}}, tenemos disponibilidad inmediata. Responde SI para confirmar.</textarea>
          <div class="row" style="margin-bottom:10px;">
            <label style="font-size:12px; display:flex; align-items:center; gap:6px; cursor:pointer;">
              <input type="checkbox" id="wpCampDual" checked /> Rotación Dual SIM
            </label>
            <label style="font-size:12px; display:flex; align-items:center; gap:6px; cursor:pointer;">
              <input type="checkbox" id="wpCampClean200" checked /> Auto-limpiar c/200 SMS
            </label>
          </div>
          <div class="row">
            <button type="button" class="btn btn-primary" style="flex:1;" onclick="saveCampaign()">Subir campaña</button>
            <button type="button" class="btn btn-danger" onclick="stopAndroid()">Detener</button>
            <button type="button" class="btn" onclick="cleanupAndroid()">Limpiar 200</button>
          </div>
          <div id="campUploadStatus" class="status-line"></div>
          <div class="divider"></div>
          <div style="font-size:12px;font-weight:700;margin-bottom:6px;">Campañas subidas</div>
          <div id="campaignsList" class="muted">Sin campañas cargadas.</div>
        </div>

        <div class="card">
          <div class="row" style="margin-bottom: 10px;">
            <h2 style="margin:0; font-size:15px;">Código QR directo al teléfono</h2>
            <select id="qrMode" style="width:auto;" onchange="refreshQr()">
              <option value="deep">App APK (bitsaje://sync)</option>
              <option value="web">Web Streamlit (?sync=)</option>
            </select>
          </div>
          <div class="row" style="margin-bottom:10px;">
            <select id="qrCampaignSelect" style="flex:1;" onchange="refreshQr()"></select>
            <label style="font-size:12px; display:flex; align-items:center; gap:6px; cursor:pointer;">
              <input type="checkbox" id="qrAutoStart" onchange="refreshQr()" /> Auto-activar
            </label>
          </div>
          <div id="qrBox" style="background:#040507;border:1px solid var(--border);border-radius:12px;padding:16px;text-align:center;min-height:220px;display:flex;align-items:center;justify-content:center;">
            Generando QR...
          </div>
          <div class="row" style="margin-top:10px;">
            <input type="text" id="qrUrlBox" readonly style="flex:1;" />
            <button type="button" class="btn" onclick="copyQrUrl()">Copiar enlace</button>
          </div>
        </div>
      </div>
    </section>

    <!-- TAB 2: CAMPAÑA -->
    <section id="tab-campana" class="tab-panel">
      <div class="grid-2">
        <div class="card">
          <h2 style="margin:0 0 12px; font-size:15px;">Configurar Campaña Dual SIM Sincrónica</h2>
          <label class="muted">Nombre de campaña</label>
          <input type="text" id="campTitle" value="Campaña Masiva" style="margin:4px 0 12px;" />

          <label class="muted">Mensaje SMS (<span id="charCount">0</span>/160)</label>
          <textarea id="campMsg" rows="4" maxlength="160" style="margin:4px 0 12px;">Hola {{nombre}}, tenemos disponibilidad inmediata. Responde SI para confirmar.</textarea>

          <div class="row" style="margin-bottom:12px;">
            <label style="font-size:12px; display:flex; align-items:center; gap:6px; cursor:pointer;">
              <input type="checkbox" id="dualSim" checked /> Rotación Dual SIM (SIM 1 ↔ SIM 2)
            </label>
            <select id="dialFormat" style="width:auto;">
              <option value="10">10 dígitos (MX)</option>
              <option value="52">+52 Nacional</option>
            </select>
          </div>

          <div class="row" style="margin-bottom:14px;">
            <label style="font-size:12px; display:flex; align-items:center; gap:6px; cursor:pointer;">
              <input type="checkbox" id="autoClean200" checked /> Auto-eliminar cada 200 SMS
            </label>
            <div class="row" style="gap:8px;">
              <span id="cleanCycleLabel" class="muted mono">Ciclo 0/200</span>
              <button type="button" class="btn" style="padding:5px 10px;" onclick="cleanupAndroid()">Limpiar</button>
            </div>
          </div>

          <button type="button" class="btn btn-primary" style="width:100%;" onclick="runCampaignSim()">
            INICIAR ENVÍO SINCRÓNICO
          </button>
          <div id="campProgress" class="status-line"></div>
        </div>

        <div class="card">
          <h2 style="margin:0 0 12px; font-size:15px;">Historial reciente</h2>
          <div id="historyList" class="muted">Aún no hay envíos registrados en esta sesión.</div>
        </div>
      </div>
    </section>

    <!-- TAB 3: GUÍA -->
    <section id="tab-guia" class="tab-panel">
      <div class="card">
        <h2 style="margin:0 0 14px; font-size:15px;">Conexión con Bitsaje APK (Android)</h2>
        <div class="grid-2">
          <div>
            <p><b>01 · Misma red Wi-Fi o QR directo</b></p>
            <p class="muted">Conecta tu PC Windows y Android al mismo Wi-Fi, o escanea el QR en Web Pad para abrir bitsaje://sync.</p>
            <div class="divider"></div>
            <p><b>02 · Enciende Web Pad en el APK</b></p>
            <p class="muted">Abre Bitsaje en tu teléfono, entra a Web Pad y pega la IP local (:8765) o código remoto.</p>
          </div>
          <div>
            <p><b>03 · Rotación Sincrónica &amp; Auto-purga 200 SMS</b></p>
            <p class="muted">Cada mensaje espera confirmación SENT antes de girar al otro chip y se limpia cada 200 mensajes.</p>
            <div class="divider"></div>
            <p><b>04 · Ajustes restringidos Android 13–15</b></p>
            <p class="muted">Si instalaste el APK desde GitHub Actions, abre Ajustes de Bitsaje > ⋮ > Permitir ajustes restringidos y activa SMS y Teléfono.</p>
          </div>
        </div>
      </div>
    </section>
  </div>

  <script>
    let savedContacts = [];
    let savedCampaigns = [];
    let simCursor = 0;
    let sentSinceLastClean = 0;
    let totalAutoCleans = 0;
    let isRunning = true;

    function switchTab(id, btn) {{
      document.querySelectorAll('.tab-panel').forEach(p => p.classList.remove('active'));
      document.querySelectorAll('.nav button').forEach(b => b.classList.remove('active'));
      document.getElementById('tab-' + id).classList.add('active');
      btn.classList.add('active');
    }}

    function toggleRunner() {{
      isRunning = !isRunning;
      document.getElementById('greyhoundStage').classList.toggle('running', isRunning);
    }}

    function normalize10(raw) {{
      const d = (raw || '').replace(/\\D/g, '');
      if (d.length === 10) return d;
      if (d.length === 12 && d.startsWith('52')) return d.slice(2);
      if (d.length === 13 && d.startsWith('521')) return d.slice(3);
      return d.length > 10 ? d.slice(-10) : null;
    }}

    function previewParse() {{
      const text = document.getElementById('rawInput').value.trim();
      if (!text) {{
        document.getElementById('previewMeta').textContent = '0 válidos';
        return;
      }}
      const lines = text.split(/\\r?\\n/).filter(Boolean);
      let count = 0;
      lines.forEach((l, idx) => {{
        if (idx === 0 && /nombre|name/i.test(l) && /tel|cel|num|phone/i.test(l)) return;
        if (normalize10(l)) count++;
      }});
      document.getElementById('previewMeta').textContent = count + ' detectados en borrador';
    }}

    function showStatus(id, msg) {{
      const el = document.getElementById(id);
      el.style.display = 'block';
      el.textContent = msg;
    }}

    function updateCycleBadge() {{
      const el = document.getElementById('cleanCycleLabel');
      if (el) el.textContent = `Ciclo ${{sentSinceLastClean}}/200 · Limpiezas: ${{totalAutoCleans}}`;
    }}

    async function loadContacts() {{
      const res = await fetch('/api/contacts');
      const data = await res.json();
      savedContacts = data.contacts || [];
      savedCampaigns = data.campaigns || [];
      sentSinceLastClean = Number(data.sentSinceLastClean || 0);
      totalAutoCleans = Number(data.totalAutoCleans || 0);
      renderContacts();
      renderCampaigns();
      renderHistory(data.history || []);
      updateCycleBadge();
      refreshQr();
    }}

    function renderContacts() {{
      document.getElementById('savedCount').textContent = String(savedContacts.length);
      const tbody = document.getElementById('contactsBody');
      if (!savedContacts.length) {{
        tbody.innerHTML = '<tr><td colspan="3" class="muted" style="text-align:center;padding:24px;">Sin contactos cargados.</td></tr>';
        return;
      }}
      tbody.innerHTML = savedContacts.map(c => `
        <tr>
          <td><b>${{escapeHtml(c.name)}}</b></td>
          <td class="mono">${{escapeHtml(c.phone10)}}</td>
          <td style="text-align:right;">
            <button type="button" class="btn btn-danger" style="padding:4px 8px;" onclick="deleteContact('${{escapeHtml(c.id)}}')">X</button>
          </td>
        </tr>
      `).join('');
    }}

    function renderCampaigns() {{
      const container = document.getElementById('campaignsList');
      const select = document.getElementById('qrCampaignSelect');
      const currentVal = select.value;
      select.innerHTML = '<option value="">Solo contactos</option>' + savedCampaigns.map(c =>
        `<option value="${{escapeHtml(c.id)}}">${{escapeHtml(c.title)}}</option>`
      ).join('');
      if (currentVal) select.value = currentVal;

      if (!savedCampaigns.length) {{
        container.textContent = 'Sin campañas cargadas.';
        return;
      }}
      container.innerHTML = savedCampaigns.map(c => `
        <div style="border-bottom:1px solid rgba(255,255,255,0.08);padding:10px 0;">
          <div class="row">
            <div>
              <b>${{escapeHtml(c.title)}}</b> <span class="mono muted">· ${{escapeHtml(c.status || 'LISTA')}}</span>
              <div class="muted">${{escapeHtml(c.message)}}</div>
            </div>
            <div class="row" style="gap:6px;">
              <button type="button" class="btn" style="padding:6px 10px;" onclick="loadCampaignIntoForm('${{escapeHtml(c.id)}}')">Cargar</button>
              <button type="button" class="btn btn-primary" style="padding:6px 10px;" onclick="activateOnAndroid('${{escapeHtml(c.id)}}')">Activar</button>
              <button type="button" class="btn btn-danger" style="padding:6px 10px;" onclick="deleteCampaign('${{escapeHtml(c.id)}}')">X</button>
            </div>
          </div>
        </div>
      `).join('');
    }}

    function renderHistory(history) {{
      const el = document.getElementById('historyList');
      if (!history.length) {{
        el.textContent = 'Aún no hay envíos registrados en esta sesión.';
        return;
      }}
      el.innerHTML = history.slice(0, 6).map(h => `
        <div style="border-bottom:1px solid rgba(255,255,255,0.1);padding:10px 0;">
          <div class="row"><b>${{escapeHtml(h.title)}}</b><span class="mono muted">${{escapeHtml(h.at)}}</span></div>
          <div class="muted">${{escapeHtml(h.strategy)}} · ${{h.count}} destinatarios</div>
        </div>
      `).join('');
    }}

    function escapeHtml(s) {{
      return String(s || '').replace(/[&<>"']/g, m => ({{'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}}[m]));
    }}

    function handleFile(input) {{
      const f = input.files && input.files[0];
      if (!f) return;
      const reader = new FileReader();
      reader.onload = () => {{
        document.getElementById('rawInput').value = String(reader.result || '');
        previewParse();
        showStatus('wpStatus', 'Archivo "' + f.name + '" cargado. Pulsa "Guardar en Host Local".');
      }};
      reader.readAsText(f);
      input.value = '';
    }}

    async function applyContacts() {{
      const rawText = document.getElementById('rawInput').value;
      const replaceAll = document.getElementById('replaceAll').checked;
      const res = await fetch('/api/contacts', {{
        method: 'POST',
        headers: {{ 'Content-Type': 'application/json' }},
        body: JSON.stringify({{ rawText, replaceAll }}),
      }});
      const data = await res.json();
      savedContacts = data.contacts || [];
      renderContacts();
      refreshQr();
      showStatus('wpStatus', 'Guardados ' + (data.added || 0) + ' nuevo(s). Total en Host Local: ' + savedContacts.length + '.');
    }}

    async function deleteContact(id) {{
      const res = await fetch('/api/contacts?id=' + encodeURIComponent(id), {{ method: 'DELETE' }});
      const data = await res.json();
      savedContacts = data.contacts || [];
      renderContacts();
      refreshQr();
    }}

    async function clearContacts() {{
      const res = await fetch('/api/contacts/clear', {{ method: 'POST' }});
      const data = await res.json();
      savedContacts = data.contacts || [];
      renderContacts();
      refreshQr();
      showStatus('wpStatus', 'Lista vaciada.');
    }}

    async function saveCampaign() {{
      const res = await fetch('/api/campaigns', {{
        method: 'POST',
        headers: {{ 'Content-Type': 'application/json' }},
        body: JSON.stringify({{
          title: document.getElementById('wpCampTitle').value,
          message: document.getElementById('wpCampMsg').value,
          simStrategy: document.getElementById('wpCampDual').checked ? 'ROTATING_DUAL_SIM' : 'SINGLE_SIM',
          autoCleanEvery200: document.getElementById('wpCampClean200').checked,
        }}),
      }});
      const data = await res.json();
      savedCampaigns = data.campaigns || [];
      renderCampaigns();
      refreshQr();
      showStatus('campUploadStatus', 'Campaña guardada. Puedes activarla en Android o incluirla en el QR.');
    }}

    async function deleteCampaign(id) {{
      const res = await fetch('/api/campaigns?id=' + encodeURIComponent(id), {{ method: 'DELETE' }});
      const data = await res.json();
      savedCampaigns = data.campaigns || [];
      renderCampaigns();
      refreshQr();
    }}

    function loadCampaignIntoForm(id) {{
      const c = savedCampaigns.find(x => x.id === id);
      if (!c) return;
      document.getElementById('campTitle').value = c.title;
      document.getElementById('campMsg').value = c.message;
      document.getElementById('dualSim').checked = c.simStrategy !== 'SINGLE_SIM';
      document.getElementById('autoClean200').checked = c.autoCleanEvery200 !== false;
      updateChars();
      showStatus('campUploadStatus', 'Campaña "' + c.title + '" cargada en la pestaña Campaña Dual SIM.');
    }}

    function normalizedPhoneBase() {{
      let targetUrl = document.getElementById('phoneUrl').value.trim();
      if (targetUrl && !/^https?:\\/\\//i.test(targetUrl)) {{
        targetUrl = 'http://' + targetUrl;
      }}
      if (targetUrl && !/:\\d+/.test(targetUrl.replace(/^https?:\\/\\//i, ''))) {{
        targetUrl = targetUrl.replace(/\\/+$/, '') + ':8765';
      }}
      return targetUrl;
    }}

    async function activateOnAndroid(id) {{
      const c = savedCampaigns.find(x => x.id === id);
      if (!c) return;
      const targetUrl = normalizedPhoneBase();
      showStatus('campUploadStatus', 'Activando "' + c.title + '" en ' + targetUrl + '...');
      const res = await fetch('/api/campaigns/activate', {{
        method: 'POST',
        headers: {{ 'Content-Type': 'application/json' }},
        body: JSON.stringify({{ targetUrl, campaign: c, contacts: savedContacts }}),
      }});
      const data = await res.json();
      if (data.ok) {{
        showStatus('campUploadStatus', 'Campaña activada remotamente en Android: ' + (data.response || 'OK'));
      }} else {{
        showStatus('campUploadStatus', 'No alcanzable por Wi-Fi (' + (data.error || '') + '). Escanea el Código QR con Auto-activar.');
      }}
    }}

    async function stopAndroid() {{
      const targetUrl = normalizedPhoneBase();
      const res = await fetch('/api/campaigns/stop', {{
        method: 'POST',
        headers: {{ 'Content-Type': 'application/json' }},
        body: JSON.stringify({{ targetUrl }}),
      }});
      const data = await res.json();
      showStatus('campUploadStatus', data.ok ? 'Envío detenido en Android.' : 'Sin respuesta en ' + targetUrl);
    }}

    async function cleanupAndroid() {{
      const targetUrl = normalizedPhoneBase();
      const res = await fetch('/api/cleanup', {{
        method: 'POST',
        headers: {{ 'Content-Type': 'application/json' }},
        body: JSON.stringify({{ targetUrl }}),
      }});
      const data = await res.json();
      sentSinceLastClean = Number(data.sentSinceLastClean || 0);
      totalAutoCleans = Number(data.totalAutoCleans || totalAutoCleans + 1);
      updateCycleBadge();
      renderHistory(data.history || []);
      showStatus('campUploadStatus', 'Limpieza de registros ejecutada (ciclo reiniciado a 0/200).');
    }}

    async function refreshQr() {{
      const mode = document.getElementById('qrMode').value;
      const campId = document.getElementById('qrCampaignSelect').value;
      const autoStart = document.getElementById('qrAutoStart').checked;
      const res = await fetch('/api/qr', {{
        method: 'POST',
        headers: {{ 'Content-Type': 'application/json' }},
        body: JSON.stringify({{ mode, campaignId: campId, autoStart }}),
      }});
      const data = await res.json();
      document.getElementById('qrUrlBox').value = data.syncUrl || '';
      const box = document.getElementById('qrBox');
      if (data.svg) {{
        box.innerHTML = data.svg;
      }} else {{
        box.textContent = 'QR listo como enlace abajo (instala qrcode para vista SVG).';
      }}
    }}

    async function copyQrUrl() {{
      const val = document.getElementById('qrUrlBox').value;
      if (!val) return;
      await navigator.clipboard.writeText(val);
      showStatus('campUploadStatus', 'Enlace QR copiado al portapapeles.');
    }}

    async function pushToPhone() {{
      const targetUrl = normalizedPhoneBase();
      if (!savedContacts.length) {{
        await applyContacts();
      }}
      showStatus('wpStatus', 'Enviando ' + savedContacts.length + ' contacto(s) a ' + targetUrl + '...');
      const res = await fetch('/api/push-phone', {{
        method: 'POST',
        headers: {{ 'Content-Type': 'application/json' }},
        body: JSON.stringify({{ targetUrl, contacts: savedContacts }}),
      }});
      const data = await res.json();
      if (data.ok) {{
        showStatus('wpStatus', 'Vinculado y sincronizado con Android: ' + (data.response || 'OK'));
      }} else {{
        showStatus('wpStatus', 'No se pudo conectar: ' + (data.error || 'Verifica la IP del teléfono o usa el QR'));
      }}
    }}

    function exportCsv() {{
      if (!savedContacts.length) return;
      const lines = ['Nombre,Numero', ...savedContacts.map(c => `"${{c.name}}",${{c.phone10}}`)];
      const blob = new Blob([lines.join('\\n')], {{ type: 'text/csv;charset=utf-8;' }});
      const a = document.createElement('a');
      a.href = URL.createObjectURL(blob);
      a.download = 'bitsaje-contactos.csv';
      a.click();
    }}

    async function copyJson() {{
      await navigator.clipboard.writeText(JSON.stringify(savedContacts, null, 2));
      showStatus('wpStatus', 'JSON copiado al portapapeles.');
    }}

    async function runCampaignSim() {{
      if (!savedContacts.length) {{
        showStatus('campProgress', 'Carga contactos en Web Pad primero.');
        return;
      }}
      const title = document.getElementById('campTitle').value || 'Campaña Masiva';
      const dual = document.getElementById('dualSim').checked;
      const autoClean = document.getElementById('autoClean200').checked;
      const fmt = document.getElementById('dialFormat').value;
      if (!isRunning) toggleRunner();

      for (let i = 0; i < savedContacts.length; i++) {{
        const c = savedContacts[i];
        const slot = dual ? (simCursor % 2) : 0;
        if (dual) simCursor = (simCursor + 1) % 2;
        const sim = slot === 0 ? 'SIM 1 · Telcel' : 'SIM 2 · UNEFON';
        const num = fmt === '10' ? c.phone10 : '+52' + c.phone10;
        sentSinceLastClean += 1;
        let cleanNote = '';
        if (autoClean && sentSinceLastClean >= 200) {{
          sentSinceLastClean = 0;
          totalAutoCleans += 1;
          await cleanupAndroid();
          cleanNote = ' · Auto-limpieza c/200 ejecutada';
        }}
        updateCycleBadge();
        showStatus('campProgress', `[${{i + 1}}/${{savedContacts.length}}] ${{sim}} → ${{c.name}} (${{num}}) · Ciclo ${{sentSinceLastClean}}/200${{cleanNote}}`);
        await new Promise(r => setTimeout(r, 260));
      }}

      const res = await fetch('/api/history', {{
        method: 'POST',
        headers: {{ 'Content-Type': 'application/json' }},
        body: JSON.stringify({{
          title,
          strategy: dual ? 'Rotación Dual SIM Sincrónica (SIM 1 ↔ SIM 2)' : 'SIM 1 Única',
          count: savedContacts.length,
          sentSinceLastClean,
          totalAutoCleans,
        }}),
      }});
      const data = await res.json();
      renderHistory(data.history || []);
      showStatus('campProgress', 'Envío sincrónico completado para ' + savedContacts.length + ' destinatario(s).');
    }}

    document.getElementById('rawInput').addEventListener('input', previewParse);
    const campMsg = document.getElementById('campMsg');
    const updateChars = () => {{ document.getElementById('charCount').textContent = String(campMsg.value.length); }};
    campMsg.addEventListener('input', updateChars);
    updateChars();
    previewParse();
    loadContacts();
  </script>
</body>
</html>"""


class BitsajeRequestHandler(BaseHTTPRequestHandler):
    server_port: int = DEFAULT_PORT

    def log_message(self, format: str, *args: Any) -> None:
        return

    def _send_json(self, status: int, payload: Any) -> None:
        raw = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.send_header("Access-Control-Allow-Origin", "*")
        self.end_headers()
        self.wfile.write(raw)

    def _read_json(self) -> Dict[str, Any]:
        length = int(self.headers.get("Content-Length", "0") or 0)
        body = self.rfile.read(length).decode("utf-8", errors="ignore") if length > 0 else "{}"
        try:
            data = json.loads(body)
            return data if isinstance(data, dict) else {}
        except Exception:
            return {}

    def _proxy_post(self, endpoint: str, body_obj: Any) -> Tuple[bool, str]:
        try:
            req = urllib.request.Request(
                endpoint,
                data=json.dumps(body_obj, ensure_ascii=False).encode("utf-8"),
                headers={"Content-Type": "text/plain"},
                method="POST",
            )
            with urllib.request.urlopen(req, timeout=5) as resp:
                return True, resp.read().decode("utf-8", errors="ignore")
        except Exception as exc:
            return False, str(exc)

    def do_GET(self) -> None:
        parsed = urllib.parse.urlparse(self.path)
        if parsed.path in ("/", "/webpad"):
            html = render_desktop_html(self.server_port).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(html)))
            self.end_headers()
            self.wfile.write(html)
            return

        if parsed.path == "/api/contacts":
            state = load_state()
            self._send_json(200, {
                "contacts": state["contacts"],
                "campaigns": state.get("campaigns", []),
                "history": state["history"],
                "sentSinceLastClean": state.get("sentSinceLastClean", 0),
                "totalAutoCleans": state.get("totalAutoCleans", 0),
                "lanUrls": get_lan_urls(self.server_port),
            })
            return

        self._send_json(404, {"error": "Not found"})

    def do_POST(self) -> None:
        parsed = urllib.parse.urlparse(self.path)

        if parsed.path == "/api/contacts":
            payload = self._read_json()
            raw_text = str(payload.get("rawText", ""))
            replace_all = bool(payload.get("replaceAll", False))
            valid, dups, rejected = parse_bulk_contacts(raw_text)
            state = load_state()
            if replace_all:
                state["contacts"] = valid
                added = len(valid)
            else:
                existing = {c["phone10"] for c in state["contacts"]}
                new_items = [c for c in valid if c["phone10"] not in existing]
                state["contacts"].extend(new_items)
                added = len(new_items)
            save_state(state)
            self._send_json(200, {
                "contacts": state["contacts"],
                "added": added,
                "duplicates": dups,
                "rejected": rejected,
            })
            return

        if parsed.path == "/api/contacts/clear":
            state = load_state()
            state["contacts"] = []
            save_state(state)
            self._send_json(200, {"contacts": []})
            return

        if parsed.path == "/api/campaigns":
            payload = self._read_json()
            msg = str(payload.get("message", "")).strip()[:160]
            if not msg:
                self._send_json(400, {"error": "Mensaje requerido"})
                return
            state = load_state()
            camp = {
                "id": str(payload.get("id") or f"camp-{int(datetime.now().timestamp())}"),
                "title": (str(payload.get("title", "")).strip() or "Campaña Web Pad")[:60],
                "message": msg,
                "simStrategy": "SINGLE_SIM" if payload.get("simStrategy") == "SINGLE_SIM" else "ROTATING_DUAL_SIM",
                "phoneFormatMode": "NATIONAL_10",
                "intervalMs": int(payload.get("intervalMs", 1500)),
                "autoCleanEvery200": bool(payload.get("autoCleanEvery200", True)),
                "status": "LISTA",
            }
            state.setdefault("campaigns", []).insert(0, camp)
            state["campaigns"] = state["campaigns"][:25]
            save_state(state)
            self._send_json(200, {"campaign": camp, "campaigns": state["campaigns"]})
            return

        if parsed.path == "/api/campaigns/activate":
            payload = self._read_json()
            target_url = str(payload.get("targetUrl", "")).strip().rstrip("/")
            if not target_url:
                self._send_json(400, {"ok": False, "error": "URL vacía"})
                return
            ok, resp = self._proxy_post(
                f"{target_url}/api/campaigns/activate",
                {"campaign": payload.get("campaign"), "contacts": payload.get("contacts", []), "autoStart": True},
            )
            self._send_json(200, {"ok": ok, "response": resp if ok else "", "error": "" if ok else resp})
            return

        if parsed.path == "/api/campaigns/stop":
            payload = self._read_json()
            target_url = str(payload.get("targetUrl", "")).strip().rstrip("/")
            ok, resp = self._proxy_post(f"{target_url}/api/campaigns/stop", {}) if target_url else (False, "URL vacía")
            self._send_json(200, {"ok": ok, "response": resp})
            return

        if parsed.path == "/api/cleanup":
            payload = self._read_json()
            target_url = str(payload.get("targetUrl", "")).strip().rstrip("/")
            state = load_state()
            state["history"] = []
            state["sentSinceLastClean"] = 0
            state["totalAutoCleans"] = int(state.get("totalAutoCleans", 0)) + 1
            save_state(state)
            if target_url:
                self._proxy_post(f"{target_url}/api/cleanup", {})
            self._send_json(200, {
                "ok": True,
                "history": [],
                "sentSinceLastClean": 0,
                "totalAutoCleans": state["totalAutoCleans"],
            })
            return

        if parsed.path == "/api/qr":
            payload = self._read_json()
            state = load_state()
            mode = str(payload.get("mode", "deep"))
            camp_id = str(payload.get("campaignId", ""))
            auto_start = bool(payload.get("autoStart", False))
            chosen = next((c for c in state.get("campaigns", []) if c.get("id") == camp_id), None)
            token = encode_sync_token(state["contacts"], campaign=chosen, auto_start=auto_start)
            sync_url = (
                f"bitsaje://sync?sync={token}"
                if mode == "deep"
                else f"https://gryhndsms.streamlit.app/?sync={token}"
            )
            svg = render_qr_svg(sync_url)
            self._send_json(200, {"syncUrl": sync_url, "svg": svg})
            return

        if parsed.path == "/api/push-phone":
            payload = self._read_json()
            target_url = str(payload.get("targetUrl", "")).strip().rstrip("/")
            contacts = payload.get("contacts", [])
            if not target_url:
                self._send_json(400, {"ok": False, "error": "URL del teléfono vacía"})
                return
            endpoint = target_url if target_url.endswith("/api/contacts") else f"{target_url}/api/contacts"
            ok, text = self._proxy_post(endpoint, contacts)
            self._send_json(200, {"ok": ok, "response": text if ok else "", "error": "" if ok else text})
            return

        if parsed.path == "/api/history":
            payload = self._read_json()
            state = load_state()
            state["history"].insert(0, {
                "title": str(payload.get("title", "Campaña Masiva")),
                "strategy": str(payload.get("strategy", "Rotación Dual SIM")),
                "count": int(payload.get("count", 0)),
                "at": datetime.now().strftime("%d/%m/%Y · %H:%M:%S"),
            })
            state["history"] = state["history"][:25]
            if "sentSinceLastClean" in payload:
                state["sentSinceLastClean"] = int(payload["sentSinceLastClean"])
            if "totalAutoCleans" in payload:
                state["totalAutoCleans"] = int(payload["totalAutoCleans"])
            save_state(state)
            self._send_json(200, {"history": state["history"]})
            return

        self._send_json(404, {"error": "Not found"})

    def do_DELETE(self) -> None:
        parsed = urllib.parse.urlparse(self.path)
        qs = urllib.parse.parse_qs(parsed.query)
        item_id = (qs.get("id") or [""])[0]
        if parsed.path == "/api/contacts":
            state = load_state()
            state["contacts"] = [c for c in state["contacts"] if c.get("id") != item_id]
            save_state(state)
            self._send_json(200, {"contacts": state["contacts"]})
            return
        if parsed.path == "/api/campaigns":
            state = load_state()
            state["campaigns"] = [c for c in state.get("campaigns", []) if c.get("id") != item_id]
            save_state(state)
            self._send_json(200, {"campaigns": state["campaigns"]})
            return
        self._send_json(404, {"error": "Not found"})


def start_server() -> Tuple[ThreadingHTTPServer, int]:
    port = DEFAULT_PORT
    for candidate in range(DEFAULT_PORT, DEFAULT_PORT + 20):
        try:
            server = ThreadingHTTPServer(("0.0.0.0", candidate), BitsajeRequestHandler)
            port = candidate
            break
        except OSError:
            continue
    else:
        server = ThreadingHTTPServer(("0.0.0.0", 0), BitsajeRequestHandler)
        port = server.server_address[1]

    BitsajeRequestHandler.server_port = port
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    return server, port


def main() -> None:
    server, port = start_server()
    url = f"http://127.0.0.1:{port}"
    try:
        import webview  # type: ignore

        webview.create_window(
            "Bitsaje · Greyhound Boost",
            url,
            width=1240,
            height=820,
            min_size=(960, 660),
            background_color="#030304",
        )
        webview.start()
    except Exception:
        webbrowser.open(url)
        try:
            threading.Event().wait()
        except KeyboardInterrupt:
            pass
    finally:
        server.shutdown()


if __name__ == "__main__":
    main()
