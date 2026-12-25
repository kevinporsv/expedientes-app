# Expedientes RGIS (Android)

App de Android que abre la web **Expedientes RGIS SV** (Google Apps Script) en una pestaña integrada de Chrome,
con ícono propio, accesos rápidos (Hoy, Buscar, Nuevo empleado, Vacaciones) y actualizaciones automáticas.

- La web se abre en una *Custom Tab*: así funciona el inicio de sesión con Google (dentro de un WebView Google lo bloquea).
- Cada cambio en `app/` publica un APK nuevo en *Releases* (GitHub Actions) y actualiza `version.json`; la app avisa sola.
- Secreto necesario: `KEYSTORE_PASSWORD`. Variable opcional: `WEB_URL` (enlace que termina en `/exec`; si falta, la app lo pide).
- Para publicar otra versión: sube `versionCode` y `versionName` en `app/build.gradle.kts`.
