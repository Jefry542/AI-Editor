# AI-Editor V38.0 — Plantillas y montajes automáticos

## Novedades
- Nuevo endpoint seguro `/auto-montage` para crear montajes MP4 con FFmpeg.
- Admite entre 2 y 8 clips ordenados y valida formato, duración y tamaño total.
- Cuatro plantillas: Social vertical (9:16), Cinemático (16:9 con ajuste suave), Vlog (16:9 con color ligero) y Limpio (16:9).
- Selecciona hasta 8 segundos de cada clip para crear un montaje compacto.
- Une escenas con fundidos y conserva el audio original con transiciones suaves cuando todos los clips tienen audio.
- Nueva interfaz Android para elegir plantilla, ejecutar el montaje y guardar el MP4 en la galería.
- El cliente exige HTTPS y envía el token de acceso en la cabecera; las claves del proveedor permanecen en el backend.

## Requisitos
- Backend con FFmpeg y dependencias indicadas en `ai-backend/requirements.txt`.
- Configurar `AI_EDITOR_TOKEN` y desplegar el backend actualizado.
- En la app, configurar URL HTTPS y token del backend.

## Límites conocidos
- Los clips se procesan en el orden seleccionado; el sistema no realiza una selección semántica de mejores escenas mediante IA.
- Se usa hasta 8 segundos por clip y no se añaden títulos ni música generada automáticamente.
- La compilación Android y una prueba de render real requieren un entorno Gradle/Android y un backend FFmpeg desplegado.
