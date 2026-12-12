# AI-Editor V40.0

Versión de auditoría final. Consulta `CHANGELOG-V40.md` para las correcciones y los resultados de las pruebas.

- Android: versionCode 40, versionName 1.40.0.
- Backend: FastAPI 2.2.0.
- Pruebas de backend: `PYTHONPATH=ai-backend pytest -q ai-backend/tests`.
- Para compilar el APK, abre el proyecto en Android Studio con JDK 17, Gradle 8.9 y Android SDK 35, o ejecuta el workflow de GitHub Actions.

Las claves `OPENAI_API_KEY`, `ELEVENLABS_API_KEY` y `AI_EDITOR_TOKEN` deben configurarse como secretos del servidor; nunca dentro del APK.
