# AI-Editor V33.0 – AI Video Effects

- Nuevo panel AI Video Effects con ocho acabados visuales seleccionables.
- Control de intensidad limitado entre 0 y 100 %.
- Nuevo endpoint autenticado `POST /video-effects` que recibe MP4/MOV y devuelve un MP4 procesado con FFmpeg.
- Lista cerrada de filtros; no se aceptan expresiones FFmpeg arbitrarias desde el cliente.
- La app guarda el resultado como nuevo video y lo carga en la previsualización; el original no se sobrescribe.
- Límite de carga 500 MB, duración máxima 2 horas y conexión HTTPS.
- Versión Android 1.33.0 (versionCode 35); backend 1.8.0.

## Configuración
Mantén `AI_EDITOR_TOKEN` en el servidor y configura la URL HTTPS/token desde la app. No introduzcas claves de proveedor en el APK.

## Pruebas
El código Python y la integridad del ZIP se verifican al empaquetar. La renderización real requiere FFmpeg instalado en el servidor. La compilación Android y el procesamiento en dispositivo deben probarse mediante CI o Android Studio.
