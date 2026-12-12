# AI-Editor V36.0 — Corrección de color con IA

## Novedades
- Nuevo panel **AI Color Correction** en la aplicación Android.
- La IA analiza fotogramas representativos y estima ajustes de exposición, contraste, saturación, gamma y temperatura de color.
- Control de intensidad de 0 a 100 %.
- Renderizado de un nuevo MP4; el archivo original permanece intacto.
- El resultado reemplaza el video activo del proyecto para previsualizarlo y continuar editando.

## Requisitos del backend
- Desplegar el backend V2.1.0.
- Configurar `AI_EDITOR_TOKEN` y `OPENAI_API_KEY` en el servidor.
- FFmpeg y ffprobe instalados; conexión HTTPS configurada en la app.
- Límite de carga de 500 MB y duración máxima de 2 horas.

## Privacidad y límites
El video se carga al backend HTTPS configurado y se envían fotogramas muestreados al modelo de visión para estimar los ajustes. No se envía la clave del proveedor desde Android. La corrección es automática y debe revisarse visualmente; el resultado puede variar según iluminación, compresión y contenido.

## Verificación
La sintaxis Python y la compilación Android deben validarse en un entorno con las dependencias correspondientes. No se declara una APK compilada sin ejecutar Gradle y probar el backend con credenciales válidas.
