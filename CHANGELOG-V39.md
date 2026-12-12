# AI-Editor V39.0 — Exportación avanzada

## Novedades
- Selector de resolución MP4: 720p, 1080p y 4K (según soporte del dispositivo y el material de origen).
- Perfiles de codificación: Automático, Eficiente, Alta calidad y Máxima calidad.
- Los perfiles manuales solicitan bitrates H.264 distintos según la resolución elegida.
- Audio AAC y contenedor MP4 para la exportación local principal.
- La frecuencia de fotogramas se conserva desde el material de origen cuando la ruta de exportación y el dispositivo lo permiten; no se ofrece un selector FPS que prometa una conversión no implementada.
- Se mantiene la exportación a Movies/AI-Editor y el flujo de recorte, efectos, audio y montaje existentes.

## Límites conocidos
- El bitrate solicitado puede ser ajustado por el codificador/dispositivo según sus capacidades.
- 4K depende del soporte del dispositivo y de las dimensiones del material de origen.
- Los perfiles de bitrate se aplican a la exportación local principal basada en Media3 Transformer; los renderizados realizados por endpoints remotos conservan la configuración del backend.
- No se ha podido compilar el APK ni ejecutar una exportación de vídeo real en este entorno; validar con Gradle/Android Studio y dispositivos de prueba antes de distribuir.
