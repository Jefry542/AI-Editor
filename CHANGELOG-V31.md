# AI-Editor V31.0 — AI Sound Effects

- Added server-side `/sound-effect` endpoint backed by ElevenLabs Sound Generation.
- Added prompt, duration (0.5–30s), and seamless-loop controls to Android.
- Generated MP3 effects are copied into app music storage and added to the existing audio-track list.
- Provider key is read only from `ELEVENLABS_API_KEY` on the backend.
- Backend version 1.6.0; Android version 1.31.0 (versionCode 33).
- Requires deploying the updated backend and setting `ELEVENLABS_API_KEY`; without it, endpoint returns a clear 503 error.
