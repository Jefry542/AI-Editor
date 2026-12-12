# AI-Editor — proyecto Android + IA — V26.0

Editor de video para Android con interfaz negra/azul, herramientas de edición local y un backend opcional de edición automática con IA.

## Funciones disponibles

- Importar y previsualizar videos.
- Línea de tiempo interactiva: ajustar inicio y final con controles deslizantes, referencias de tiempo y siete miniaturas de fotogramas generadas localmente; tocar una miniatura mueve el inicio del recorte. La duración se detecta automáticamente.
- Recortar clips, ajustar rotación y zoom, aplicar estilo violeta y cámara lenta.
- Añadir música, ajustar su volumen y trabajar con subtítulos manuales o archivos SRT.
- Exportar videos mediante Media3.
- **IA REAL: editar y exportar**: subir el video al backend HTTPS, analizar fotogramas, seleccionar un fragmento, intentar transcribir el audio y recibir un MP4 renderizado por FFmpeg.

## Requisitos para IA real

La función remota necesita desplegar `ai-backend/` con FFmpeg, ffprobe, `OPENAI_API_KEY` y `AI_EDITOR_TOKEN`. La clave de API permanece en el servidor; en la app solo se introduce la URL HTTPS y el token de acceso. Consulta `ai-backend/README.md`.

El modo IA remoto sube el video al servidor y envía muestras visuales al proveedor de IA. El audio puede enviarse al servicio de transcripción. Comparte únicamente videos que tengas permiso para subir.

## Compilar APK

El repositorio incluye `.github/workflows/build.yml`. Súbelo a GitHub y ejecuta **Actions → Build AI-Editor APK → Run workflow**. Cuando termine correctamente, descarga el artefacto `AI-Editor-debug-apk` desde la ejecución. También se ejecuta al hacer push a `main` o `master`.

La compilación debe validarse en GitHub Actions o en un entorno Android con Gradle; que el ZIP se abra correctamente no significa que el APK ya esté compilado.

## Límites actuales

La edición automática actual no genera música original, no clona voces y no elimina fondos de video. Los subtítulos dependen de que el servicio de transcripción reconozca el audio. Las funciones locales y la edición remota son flujos distintos.


## V26.0 — Previsualización y navegación
- Reproductor integrado con barra de búsqueda arrastrable.
- Muestra el tiempo actual y la duración total del video.
- Permite pausar y reanudar la previsualización sin abrir controles externos.
- La posición se actualiza durante la reproducción y el arrastre permite buscar con precisión.


## V27.0 — Editor multipista
- La secuencia de video admite varios clips ordenables.
- Se pueden añadir varias capas de audio; cada una se mezcla como secuencia independiente y puede quitarse desde la pantalla de audio.
- Las pistas de audio se guardan en el proyecto local y se restauran al volver a abrirlo.
- El volumen controla la mezcla de las capas de audio.
- La exportación mantiene el flujo de edición automática existente.

Nota: la pista de subtítulos permite gestionar/importar cues en el proyecto; la incrustación completa de todos los subtítulos en el MP4 sigue siendo una mejora pendiente. La compilación Android debe verificarse en GitHub Actions o con Gradle instalado.


## V28.0 — Transiciones reales entre clips

- La exportación de transiciones usa el endpoint HTTPS `/transition-export` del backend.
- Admite de 2 a 8 clips, con fundido, deslizamiento, zoom o transición suave mediante FFmpeg `xfade`.
- Si todos los clips contienen audio, sus pistas originales se unen con `acrossfade`. Si alguno no tiene audio, el render de transición se genera sin audio.
- Esta exportación específica no incorpora las pistas de música independientes del editor.
- Requiere que el servidor esté actualizado a backend 1.3.0 y tenga configurado `AI_EDITOR_TOKEN`. No requiere `OPENAI_API_KEY` para esta ruta.


## V29.0 — Audio Studio

La sección Música y audio permite controlar por separado el nivel de la música y del audio original, configurar fundidos de entrada y salida y solicitar al backend un MP4 mezclado. Requiere desplegar `ai-backend` V1.4.0 con FFmpeg y configurar HTTPS más `AI_EDITOR_TOKEN`. El endpoint `/audio-mix` admite hasta ocho pistas musicales; los archivos se procesan temporalmente en el servidor y se eliminan al terminar.


## V30.0 — Audio Studio: voz IA

La tarjeta Música y audio incluye Voz IA / Narración. Escribe hasta 4.000 caracteres, configura el servidor HTTPS y el token, y genera un MP3 que se añade a las pistas del proyecto. Después puedes mezclarlo con el video y otras pistas desde Audio Studio. El servidor debe desplegarse con el backend V1.5.0 y una clave API con acceso al modelo de voz.

## V30.0 — Voz IA

En Música y audio puedes escribir una narración de hasta 4.000 caracteres y generar un MP3 con voz sintética. El audio se añade a las pistas del proyecto y luego puedes mezclarlo con el video desde Audio Studio. Requiere el backend V1.5.0 desplegado con HTTPS y `OPENAI_API_KEY` configurada en el servidor.


## V31.0 — Efectos de sonido IA

La sección **Efectos de sonido IA** permite describir un efecto, elegir una duración de 0,5 a 30 segundos y opcionalmente solicitar un bucle. El MP3 generado se incorpora a las pistas de audio y puede mezclarse con el video desde Audio Studio. Requiere `ELEVENLABS_API_KEY` configurada como secreto en el backend, además de la URL HTTPS y el token de AI-Editor. La clave nunca se guarda en Android.


## V32.0 – AI Music Studio

Genera una pista musical original desde una descripción y añádela a las pistas de audio del proyecto. Requiere desplegar el backend V1.7.0 y configurar `ELEVENLABS_API_KEY` como secreto del servidor; nunca incluyas esa clave en el APK. La generación puede consumir créditos.


## V33.0 – AI Video Effects
Incluye ocho efectos visuales con intensidad ajustable y renderizado MP4 en el backend FFmpeg (`POST /video-effects`). Consulta `CHANGELOG-V33.md`.


## V34 — AI Background Remover

The Android app includes an AI background-removal panel. Configure the HTTPS backend and `AI_EDITOR_TOKEN`, then choose a blurred, green, blue, black, or white replacement background. The backend must install `rembg[cpu]` and Pillow from `ai-backend/requirements.txt`; its first use downloads the U2-Net model. For reliable processing, start with clips up to 60 seconds and deploy on a server with adequate RAM, CPU and disk. The endpoint returns a newly rendered MP4 and leaves the original file unchanged.


## V35.0 — Subtítulos inteligentes
En la tarjeta **Subtítulos**, pulsa **Generar subtítulos con IA** para transcribir automáticamente el diálogo del video. La app añade los cues sincronizados a la pista existente; puedes editarlos quitándolos o añadiendo otros, e importar/exportar SRT. Requiere desplegar el backend V2.0.0 con HTTPS, `OPENAI_API_KEY`, `AI_EDITOR_TOKEN`, FFmpeg y ffprobe. Admite videos de hasta 30 minutos, sujetos al límite de tamaño de audio de la API. El audio se envía al servicio de transcripción; revisa el resultado antes de usarlo.


## V36.0 — Corrección de color con IA
El panel **AI Color Correction** analiza fotogramas representativos con el modelo de visión configurado y calcula ajustes de brillo, contraste, saturación, gamma y temperatura. Permite regular la intensidad y genera un MP4 nuevo sin sobrescribir el original. Requiere backend V2.1.0, HTTPS, `AI_EDITOR_TOKEN`, `OPENAI_API_KEY`, FFmpeg y ffprobe.


## V37 — Seguimiento de objetos

El backend incluye `POST /object-tracking`, que recibe un video y una región inicial normalizada (`x`, `y`, `width`, `height`) y devuelve un MP4 con el seguimiento visual. El cliente Android expone `AICloudEditor.trackObject(...)`. Instala las dependencias con `pip install -r ai-backend/requirements.txt`. La interfaz táctil para seleccionar la región debe conectarse al método del cliente; consulta `CHANGELOG-V37.md`.


## V40.0 — Auditoría final

Consulta `README-V40.md` y `CHANGELOG-V40.md` para las correcciones, las pruebas ejecutadas y las limitaciones que requieren Android Studio o credenciales del servidor.
