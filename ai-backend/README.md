# AI-Editor — servidor de edición automática

Este backend recibe un video desde la app Android, analiza fotogramas con un modelo de visión, intenta generar subtítulos a partir del audio y renderiza un MP4 final con FFmpeg.

## Requisitos

- Python 3.11 o superior.
- FFmpeg y ffprobe instalados; FFmpeg debe incluir `libx264` y el filtro `subtitles` (libass).
- Un servidor con HTTPS público.
- Una clave de API válida configurada únicamente como secreto del servidor.

## Despliegue

1. Despliega esta carpeta con Docker o en un hosting Python.
2. Configura estas variables secretas:
   - `OPENAI_API_KEY`: clave de OpenAI, solo en el servidor.
   - `ELEVENLABS_API_KEY`: opcional; habilita la generación de efectos de sonido IA, solo en el servidor.
   - `AI_EDITOR_TOKEN`: token largo de acceso que también introducirás en la app.
   - `OPENAI_VISION_MODEL`: opcional; por defecto `gpt-4o-mini`.
   - `PORT`: opcional; por defecto `8080`.
3. Expón el servicio mediante HTTPS.
4. Comprueba `https://TU-DOMINIO/health`. `model_configured` y `access_token_configured` deben aparecer como `true`.
5. En AI-Editor, introduce la URL HTTPS y el mismo token. Importa un video, escribe la instrucción y pulsa **IA REAL: editar y exportar**.

### Ejecución local

```bash
cd ai-backend
python -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
export OPENAI_API_KEY='tu-clave'
export AI_EDITOR_TOKEN='un-token-largo'
uvicorn main:app --host 0.0.0.0 --port 8080
```

## API

- `GET /health`: estado de configuración y disponibilidad local de FFmpeg, ffprobe, OpenCV y rembg (sin revelar secretos).
- `POST /analyze`: devuelve un plan JSON. Multipart: `file`, `instruction`; header: `X-AI-Editor-Token`.
- `POST /auto-edit`: recibe el mismo multipart y header, y devuelve el MP4 final (`video/mp4`). Este es el endpoint que usa el botón de edición automática de Android.

## Límites y privacidad

- Tamaño máximo de entrada: 500 MB. Duración máxima: 2 horas.
- El modo IA real sube el video al servidor. Fotogramas seleccionados se envían al proveedor para análisis y el audio puede enviarse al servicio de transcripción. Usa solo material que tengas permiso para compartir.
- Los archivos temporales se eliminan al finalizar la solicitud.
- El render aplica recorte/zoom, un ajuste de color opcional, ralentización opcional y subtítulos cuando la transcripción funciona. Conserva el audio original.
- Esta versión no genera música original, no clona voces y no elimina el fondo del video.
- La clave de API nunca debe colocarse en el APK, GitHub ni en el campo de token de la app.


### Transiciones entre clips (V1.3.0)

`POST /transition-export` acepta de 2 a 8 archivos en el campo multipart `files`, un campo `transition` (`fade`, `slide`, `zoom` o `smooth`) y el encabezado `X-AI-Editor-Token`. Devuelve un MP4 renderizado con FFmpeg `xfade`. El total de archivos está limitado a 500 MB; cada clip debe durar más de 1.5 segundos.


### Audio Studio (V1.4.0)

`POST /audio-mix` recibe `video` (MP4/MOV), entre 1 y 8 archivos `music_files`, `music_volume` (0–2), `source_volume` (0–2), `fade_in` y `fade_out` (segundos, 0–10), más el encabezado `X-AI-Editor-Token`. Devuelve un MP4 con las pistas de música mezcladas con el audio original (si existe), limitación de picos y fundidos de entrada/salida. El límite conjunto de archivos es 500 MB.


### Voz IA / Narración (V1.5.0)

`POST /voiceover` recibe `text` (hasta 4.000 caracteres), `voice` (alloy, ash, ballad, coral, echo, fable, onyx, nova, sage o shimmer) y `style`, además del encabezado `X-AI-Editor-Token`. Devuelve un MP3 generado con `gpt-4o-mini-tts`. La clave `OPENAI_API_KEY` permanece únicamente en el servidor. La app añade el MP3 generado como una pista de audio que después puede mezclarse con el video mediante `/audio-mix`.


### Efectos de sonido IA (V1.6.0)

`POST /sound-effect` recibe `prompt` (hasta 500 caracteres), `duration_seconds` (0,5–30), `loop` y `X-AI-Editor-Token`. Devuelve un MP3 generado con ElevenLabs Sound Effects. Usa el modelo v3 para efectos normales y v2 para bucles. Configura `ELEVENLABS_API_KEY` como secreto del servidor; nunca la incluyas en el APK ni en GitHub. El coste y los límites dependen del plan del proveedor.


### AI Music Studio (V1.7.0)

Configura `ELEVENLABS_API_KEY` únicamente en el servidor para habilitar `POST /music-generate`. El endpoint acepta `prompt`, `duration_seconds` (3–120) e `instrumental`; usa Eleven Music `music_v2_5` y devuelve MP3. La clave nunca se incluye en la aplicación Android. La generación consume créditos del proveedor: supervisa el uso y la facturación con un adulto.


### Subtítulos inteligentes (V2.0.0)
`POST /subtitles-generate` recibe `file` (video MP4/MOV) y `X-AI-Editor-Token`; extrae el audio con FFmpeg y devuelve un archivo SRT mediante transcripción automática. Admite videos de hasta 30 minutos y audio extraído de hasta 24 MB. Requiere `OPENAI_API_KEY`, `AI_EDITOR_TOKEN`, FFmpeg y ffprobe. El idioma se detecta automáticamente.

### Corrección de color con IA (V2.1.0)

La ruta `POST /color-correction` recibe un MP4/MOV, extrae entre 3 y 6 fotogramas y los analiza con el modelo de visión configurado en `OPENAI_VISION_MODEL` (por defecto `gpt-4o-mini`). La IA estima brillo, contraste, saturación, gamma y temperatura; el servidor limita los valores y usa FFmpeg para generar un nuevo MP4. La intensidad se envía como campo multipart `intensity` entre 0 y 1. Requiere `AI_EDITOR_TOKEN`, `OPENAI_API_KEY`, FFmpeg y ffprobe. El video se procesa en el backend configurado y los fotogramas muestreados se envían a OpenAI; informa a los usuarios y procesa solo material que tengan permiso para compartir.


### Verificación del backend

Desde la raíz del proyecto, ejecuta `python -m compileall -q ai-backend` y `PYTHONPATH=ai-backend pytest -q ai-backend/tests`. Estas pruebas comprueban el contrato OpenAPI, la protección por token y el endpoint de salud; no sustituyen las pruebas con claves reales del proveedor ni la validación de un render en el servidor de despliegue.
