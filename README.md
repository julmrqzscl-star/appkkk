# Bitsaje · powered by Greyhound Boost

Aplicación nativa Android en Kotlin y Jetpack Compose para **envío masivo de campañas SMS** directamente desde tu teléfono usando tus propias tarjetas SIM, con identidad en mármol oscuro y dorado.

## Apartados principales
1. **Campaña Masiva & Sistema Rotativo Dual SIM**:
   - Personalización con variables `{nombre}` y `{rol}`.
   - Botón dedicado de **Rotación Dual SIM (`SIM 1 ↔ SIM 2`)** para alternar automáticamente entre dos tarjetas SIM y distribuir la carga de envíos.
   - Formato configurable a **10 dígitos nacionales** (recomendado para UNEFON/AT&T México) o `+52`.
   - Animación en tiempo real del **Galgo Cyborg** corriendo durante el despacho de campaña, con botón para detener en cualquier momento.
2. **Web Pad & Listas de Contacto**:
   - **Servidor Web Pad Wi-Fi Local** integrado en el teléfono (`http://<IP>:8765`) para subir listas CSV/TXT desde la computadora.
   - Importación directa de archivos `.csv`, `.txt` o `.json` y carga por pegado masivo con deduplicación automática a 10 dígitos.
3. **Historial de Campañas**:
   - Registro inmediato (`Enviando...`) y confirmación real (`Enviado` / `Error`) vía `BroadcastReceiver` indicando qué SIM envió cada mensaje.

## Compilar APK gratis en GitHub Actions
1. Sube este proyecto a un repositorio en GitHub (incluyendo `.github/workflows/build-apk.yml`).
2. Ve a **Actions** y ejecuta o espera a que concluya **Compilar APK Bitsaje**.
3. Descarga el artefacto **Bitsaje-app-debug**, descomprímelo e instala `app-debug.apk`.
