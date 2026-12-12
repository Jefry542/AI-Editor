# AI-Editor V34.0 — AI Background Remover

- Added authenticated `POST /background-remove` endpoint.
- Uses rembg U2-Net segmentation to isolate the foreground in video frames.
- Supports blurred original, green, blue, black and white backgrounds.
- Rebuilds a new MP4 at 12 fps / up to 720p and preserves source audio when present.
- Safety limits: MP4/MOV, 500 MB upload, maximum 60 seconds, allow-listed background values, HTTPS client, server-side access token.
- Added Android controls and automatic download/preview replacement.
- Backend version 1.9.0; Android version 1.34.0 (versionCode 36).

## Backend requirements

Install `ai-backend/requirements.txt`. The first successful request downloads the U2-Net model, so allow sufficient disk, RAM and CPU. This feature is computationally expensive; test on short clips first. API credentials remain on the server.

## Verification

Python syntax and ZIP integrity checked. A live rembg render and Android APK build were not run in this environment.
