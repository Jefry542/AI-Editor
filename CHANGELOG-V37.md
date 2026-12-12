# V37 — Seguimiento de objetos

- Añadido endpoint autenticado `POST /object-tracking` al backend.
- El usuario indica un rectángulo de selección con coordenadas normalizadas (0–1) sobre el primer fotograma.
- Seguimiento frame a frame con tracker CSRT (KCF como alternativa cuando está disponible).
- Renderizado H.264 con un marco visual de seguimiento y etiqueta de estado.
- Conservación de la pista de audio original durante la exportación.
- Añadido `AICloudEditor.trackObject(...)` para subir el vídeo y descargar el MP4 procesado desde la app Android.
- Dependencia `opencv-contrib-python-headless` añadida al backend.

## Configuración

Reinstalar dependencias del backend (`pip install -r requirements.txt`) y reiniciar el servicio. La app debe llamar `AICloudEditor.trackObject` desde un flujo de selección de región; esta entrega añade el motor y el cliente, no una interfaz táctil de selección integrada en la pantalla principal.

## Limitaciones

El seguimiento comienza desde la región seleccionada en el primer fotograma. Puede perder el objeto si queda oculto, sale del encuadre o cambia mucho de apariencia. No realiza identificación semántica automática de personas/objetos.
