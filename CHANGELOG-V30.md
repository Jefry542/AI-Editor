# AI-Editor V30.0 — Voz IA y narración

- Añadido endpoint seguro `/voiceover` en el backend.
- Generación de narración MP3 con `gpt-4o-mini-tts`; la clave API solo existe en el servidor.
- Campo de texto de hasta 4.000 caracteres en Android.
- El MP3 generado se añade automáticamente como una pista de audio del proyecto.
- Puede mezclarse después con el audio original y música mediante `/audio-mix`.
- Añadidos mensajes de error para token, servidor, texto vacío y respuesta MP3 inválida.
- Backend actualizado a 1.5.0; app a 1.30.0 (versionCode 32).

## Requisitos y límites

- Requiere desplegar el backend V1.5.0, HTTPS y `OPENAI_API_KEY` configurada en el servidor.
- La generación de voz requiere acceso del proveedor al modelo `gpt-4o-mini-tts` y puede tener coste de API.
- No clona voces ni imita la voz de una persona real.
- APK no compilado ni probado en dispositivo en este entorno.
