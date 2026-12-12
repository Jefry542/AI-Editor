# AI-Editor V29.0 — Audio Studio

## Novedades
- Mezcla real en el backend mediante FFmpeg con hasta 8 pistas musicales.
- Control separado del volumen de la música y del audio original.
- Fundidos configurables de entrada y salida (0 a 10 segundos).
- Limitador de picos para reducir clipping en la mezcla final.
- Exportación MP4 desde la sección Música y audio.
- Endpoint protegido `POST /audio-mix`, compatible con el token del servidor.

## Requisitos
- Desplegar `ai-backend` versión 1.4.0.
- HTTPS y `AI_EDITOR_TOKEN` configurado.
- FFmpeg/ffprobe disponibles en el servidor.

## Limitaciones conocidas
- El APK no se compiló en este entorno; debe compilarse con GitHub Actions o Android Studio.
- La mezcla aplica un volumen maestro común a las pistas musicales; los controles individuales por pista quedan para una versión posterior.
