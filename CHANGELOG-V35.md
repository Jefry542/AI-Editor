# AI-Editor V35.0 — Subtítulos inteligentes

## Novedades
- Nuevo botón **Generar subtítulos con IA** en la sección Subtítulos.
- Transcripción automática del diálogo con detección automática del idioma.
- Conversión de audio en el backend y devolución de subtítulos SRT sincronizados.
- Los subtítulos generados se incorporan a la pista existente y pueden revisarse, quitarse y exportarse como SRT.
- La función usa el backend HTTPS configurado en la app; las claves del proveedor permanecen en el servidor.

## Requisitos del backend
- Desplegar esta versión del backend (2.0.0).
- Configurar `OPENAI_API_KEY` y `AI_EDITOR_TOKEN` como secretos del servidor.
- Tener FFmpeg y ffprobe instalados.
- Videos MP4/MOV de hasta 30 minutos; audio extraído limitado a 24 MB para la transcripción.

## Privacidad y límites
El video se envía al backend configurado y el audio extraído se transmite al proveedor de transcripción. Usa videos que tengas permiso para procesar. El idioma se detecta automáticamente; no se fuerza una traducción. El resultado debe revisarse, especialmente con ruido, música o varias voces.

## Verificación
Se actualizaron la app Android y el endpoint del backend. La compilación APK y la transcripción real requieren un entorno Android/Gradle y credenciales válidas del servidor; no se declara una APK compilada sin ejecutar esas pruebas.
