# AI-Editor V40.0 — Auditoría final y correcciones

## Correcciones
- Actualizada la versión Android a `versionCode 40` / `versionName 1.40.0`.
- Actualizada la versión del backend a `2.2.0`.
- El perfil de bitrate de exportación ahora se restaura y persiste junto con la configuración del proyecto.
- La acción de edición IA ahora valida que estén configurados tanto la URL HTTPS como el token antes de iniciar la solicitud.
- El endpoint `/health` informa disponibilidad de FFmpeg, ffprobe, OpenCV y rembg, además del estado de configuración, sin exponer secretos.
- El seguimiento de objetos conserva el primer fotograma (evita un desfase de un fotograma frente al audio) y normaliza FPS/dimensiones de entrada.
- Eliminado el parámetro `follow_crop` que no tenía implementación efectiva en el endpoint de seguimiento.
- Añadidas pruebas automatizadas del contrato OpenAPI, control de acceso y endpoint de salud.

## Verificaciones realizadas en este entorno
- `python -m compileall -q ai-backend`: correcto.
- `PYTHONPATH=ai-backend pytest -q ai-backend/tests`: 4 pruebas aprobadas.
- Importación de FastAPI y generación del esquema OpenAPI: correcto.
- Se revisaron las rutas y los campos multipart usados por el cliente Android frente al backend.

## Limitaciones que siguen requiriendo entorno externo
- No se pudo compilar Android: no hay Gradle ni Android SDK instalados en este entorno.
- No se probaron llamadas reales a OpenAI/ElevenLabs: requieren credenciales válidas y un backend desplegado.
- No se ejecutó una exportación real en un dispositivo Android ni una prueba de render de extremo a extremo en el servidor final.
- El endpoint de seguimiento existe en el backend y su cliente HTTP existe, pero la interfaz Android de selección táctil del objeto no está integrada todavía.
- La eliminación de fondo requiere instalar y validar `rembg` en el entorno de despliegue.

No se afirma que el proyecto esté libre de todo error posible ni que el APK esté compilado. Las comprobaciones anteriores describen exactamente lo que sí pudo verificarse.
