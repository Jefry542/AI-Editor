import base64
import json
import math
import os
import shutil
import subprocess
import tempfile
from pathlib import Path

import requests
from fastapi import FastAPI, File, Form, Header, HTTPException, UploadFile
from fastapi.responses import FileResponse
from starlette.background import BackgroundTask

app = FastAPI(title="AI-Editor Full Auto-Edit Backend", version="2.2.0")
MAX_BYTES = 500 * 1024 * 1024
MODEL = os.getenv("OPENAI_VISION_MODEL", "gpt-4o-mini")
OPENAI_API_KEY = os.getenv("OPENAI_API_KEY", "")
AI_EDITOR_TOKEN = os.getenv("AI_EDITOR_TOKEN", "")
ELEVENLABS_API_KEY = os.getenv("ELEVENLABS_API_KEY", "")


def run(cmd, timeout=180):
    result = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout)
    if result.returncode:
        raise RuntimeError(result.stderr[-1500:] or "Media processing failed")
    return result.stdout.strip()


@app.get("/health")
def health():
    """Report runtime capabilities without exposing secret values."""
    import importlib.util
    try:
        import cv2
        tracker_available = any((
            getattr(getattr(cv2, "legacy", None), "TrackerCSRT_create", None),
            getattr(cv2, "TrackerCSRT_create", None),
            getattr(getattr(cv2, "legacy", None), "TrackerKCF_create", None),
            getattr(cv2, "TrackerKCF_create", None),
        ))
    except Exception:
        tracker_available = False
    return {
        "ok": True,
        "version": app.version,
        "model_configured": bool(OPENAI_API_KEY),
        "sound_effects_configured": bool(ELEVENLABS_API_KEY),
        "access_token_configured": bool(AI_EDITOR_TOKEN),
        "ffmpeg_available": shutil.which("ffmpeg") is not None,
        "ffprobe_available": shutil.which("ffprobe") is not None,
        "opencv_available": importlib.util.find_spec("cv2") is not None,
        "object_tracking_available": tracker_available,
        "background_removal_available": importlib.util.find_spec("rembg") is not None,
    }


@app.post("/analyze")
async def analyze(
    file: UploadFile = File(...),
    instruction: str = Form("Create the best polished edit for this footage."),
    x_ai_editor_token: str = Header(default=""),
):
    if not AI_EDITOR_TOKEN:
        raise HTTPException(503, "El administrador debe configurar AI_EDITOR_TOKEN antes de habilitar el servicio.")
    if x_ai_editor_token != AI_EDITOR_TOKEN:
        raise HTTPException(401, "Token de acceso de AI-Editor no válido.")
    if not OPENAI_API_KEY:
        raise HTTPException(503, "El administrador aún no configuró OPENAI_API_KEY en el servidor.")
    if file.content_type not in {"video/mp4", "video/quicktime", "video/x-m4v", "application/octet-stream"}:
        raise HTTPException(415, "Formato no compatible. Usa MP4 o MOV.")

    with tempfile.TemporaryDirectory(prefix="aieditor-") as work:
        video = Path(work) / "source.mp4"
        size = 0
        with video.open("wb") as dst:
            while chunk := await file.read(1024 * 1024):
                size += len(chunk)
                if size > MAX_BYTES:
                    raise HTTPException(413, "El video supera el límite de 500 MB.")
                dst.write(chunk)
        if size == 0:
            raise HTTPException(400, "El archivo de video está vacío.")

        try:
            duration = float(run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "default=noprint_wrappers=1:nokey=1", str(video)]))
            if duration <= 0 or duration > 7200:
                raise ValueError("Video duration outside supported range")
            count = min(12, max(4, int(duration / 8) + 1))
            frames = []
            for i in range(count):
                at = min(max(0.1, duration * (i + 0.5) / count), max(0.1, duration - 0.1))
                frame = Path(work) / f"frame-{i}.jpg"
                run(["ffmpeg", "-loglevel", "error", "-ss", str(at), "-i", str(video), "-frames:v", "1", "-vf", "scale=768:-2:force_original_aspect_ratio=decrease", "-q:v", "5", str(frame)])
                if frame.exists():
                    encoded = base64.b64encode(frame.read_bytes()).decode("ascii")
                    frames.append({"type": "image_url", "image_url": {"url": f"data:image/jpeg;base64,{encoded}", "detail": "low"}})
            if len(frames) < 2:
                raise ValueError("Could not extract enough frames")
        except Exception as exc:
            raise HTTPException(422, f"No se pudo analizar el video: {exc}") from exc

        system = """You are a senior professional video editor. Inspect the supplied sampled frames from one video and return ONLY valid JSON. Understand the actual visible content, identify the strongest coherent segment, and propose a practical edit that can be rendered by a mobile editor. Do not invent events that are not visible. Choose a trim no longer than 60 seconds unless the full video is shorter. Use timestamps in milliseconds relative to the original video. Return keys: start_ms integer, end_ms integer, title string <=80 chars, zoom number 1.0-1.35, rotation number -180..180, slow_motion boolean, purple_look boolean, quality one of 720p/1080p/4K, explanation string in Spanish, confidence number 0..1. Prefer subtle effects; only use slow motion when the visual content benefits from it. If uncertain, preserve the full video and explain."""
        user_content = [{"type": "text", "text": f"Video duration: {duration:.2f} seconds. User request: {instruction}\nFrames are sampled in chronological order across the video."}] + frames
        try:
            response = requests.post(
                "https://api.openai.com/v1/chat/completions",
                headers={"Authorization": f"Bearer {OPENAI_API_KEY}", "Content-Type": "application/json"},
                json={"model": MODEL, "temperature": 0.2, "response_format": {"type": "json_object"}, "messages": [{"role": "system", "content": system}, {"role": "user", "content": user_content}]},
                timeout=150,
            )
            response.raise_for_status()
            content = response.json()["choices"][0]["message"]["content"]
            plan = json.loads(content)
            start = max(0, min(int(plan.get("start_ms", 0)), int(duration * 1000) - 1000))
            end = max(start + 1000, min(int(plan.get("end_ms", duration * 1000)), int(duration * 1000)))
            return {
                "start_ms": start,
                "end_ms": end,
                "title": str(plan.get("title", "VIDEO EDITADO POR IA"))[:80],
                "zoom": max(1.0, min(1.35, float(plan.get("zoom", 1.0)))),
                "rotation": max(-180.0, min(180.0, float(plan.get("rotation", 0.0)))),
                "slow_motion": bool(plan.get("slow_motion", False)),
                "purple_look": bool(plan.get("purple_look", False)),
                "quality": plan.get("quality", "1080p") if plan.get("quality") in {"720p", "1080p", "4K"} else "1080p",
                "explanation": str(plan.get("explanation", "Edición propuesta por IA."))[:1000],
                "confidence": max(0.0, min(1.0, float(plan.get("confidence", 0.5)))),
            }
        except requests.RequestException as exc:
            raise HTTPException(502, f"Error al conectar con el proveedor de IA: {exc}") from exc
        except (KeyError, ValueError, TypeError, json.JSONDecodeError) as exc:
            raise HTTPException(502, f"La IA devolvió una respuesta no válida: {exc}") from exc


@app.post("/auto-edit")
async def auto_edit(
    file: UploadFile = File(...),
    instruction: str = Form("Crea una edición profesional, dinámica y limpia."),
    x_ai_editor_token: str = Header(default=""),
):
    """Analyze the footage, transcribe its audio, render a finished MP4 and return it."""
    if not AI_EDITOR_TOKEN:
        raise HTTPException(503, "El administrador debe configurar AI_EDITOR_TOKEN.")
    if x_ai_editor_token != AI_EDITOR_TOKEN:
        raise HTTPException(401, "Token de acceso no válido.")
    if not OPENAI_API_KEY:
        raise HTTPException(503, "Falta OPENAI_API_KEY en el servidor.")
    if file.content_type not in {"video/mp4", "video/quicktime", "video/x-m4v", "application/octet-stream"}:
        raise HTTPException(415, "Usa un video MP4 o MOV.")

    instruction = (instruction or "").strip()[:2000] or "Crea una edición profesional, dinámica y limpia."
    work = tempfile.mkdtemp(prefix="aieditor-render-")
    video = Path(work) / "source.mp4"
    output = Path(work) / "AI-Editor-final.mp4"
    try:
        size = 0
        with video.open("wb") as dst:
            while chunk := await file.read(1024 * 1024):
                size += len(chunk)
                if size > MAX_BYTES:
                    raise HTTPException(413, "El video supera el límite de 500 MB.")
                dst.write(chunk)
        if not size:
            raise HTTPException(400, "El video está vacío.")

        duration = float(run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "default=noprint_wrappers=1:nokey=1", str(video)]))
        if duration <= 0 or duration > 7200:
            raise HTTPException(422, "La duración máxima permitida es de 2 horas.")
        frame_count = min(12, max(4, int(duration / 8) + 1))
        frames = []
        for i in range(frame_count):
            at = min(max(0.1, duration * (i + 0.5) / frame_count), max(0.1, duration - 0.1))
            frame = Path(work) / f"frame-{i}.jpg"
            run(["ffmpeg", "-y", "-loglevel", "error", "-ss", str(at), "-i", str(video), "-frames:v", "1", "-vf", "scale=768:-2:force_original_aspect_ratio=decrease", "-q:v", "5", str(frame)])
            if frame.exists():
                frames.append({"type": "image_url", "image_url": {"url": "data:image/jpeg;base64," + base64.b64encode(frame.read_bytes()).decode("ascii"), "detail": "low"}})
        if len(frames) < 2:
            raise HTTPException(422, "No se pudieron analizar los fotogramas.")

        system = "Eres editor audiovisual profesional. Devuelve solo JSON válido con start_ms, end_ms, title, zoom (1.0-1.2), slow_motion (boolean), purple_look (boolean), explanation (español). Elige el mejor fragmento coherente de máximo 60 segundos; no inventes eventos."
        resp = requests.post("https://api.openai.com/v1/chat/completions", headers={"Authorization": f"Bearer {OPENAI_API_KEY}"}, json={"model": MODEL, "temperature": 0.2, "response_format": {"type": "json_object"}, "messages": [{"role": "system", "content": system}, {"role": "user", "content": [{"type": "text", "text": f"Duración {duration:.2f}s. Instrucción: {instruction}. Fotogramas cronológicos."}] + frames}]}, timeout=180)
        resp.raise_for_status()
        plan = json.loads(resp.json()["choices"][0]["message"]["content"])
        start = max(0, min(int(plan.get("start_ms", 0)), int(duration * 1000) - 1000))
        end = max(start + 1000, min(int(plan.get("end_ms", duration * 1000)), int(duration * 1000)))
        title = str(plan.get("title", "AI-EDITOR"))[:70]
        zoom = max(1.0, min(1.2, float(plan.get("zoom", 1.0))))
        slow = bool(plan.get("slow_motion", False))
        purple = bool(plan.get("purple_look", False))

        # Speech transcription is optional: silent footage still renders normally.
        subtitle_filter = ""
        audio = Path(work) / "audio.mp3"
        try:
            run(["ffmpeg", "-y", "-loglevel", "error", "-ss", str(start / 1000), "-i", str(video), "-t", str((end - start) / 1000), "-vn", "-ac", "1", "-ar", "16000", str(audio)])
            if audio.exists() and audio.stat().st_size > 1000:
                with audio.open("rb") as af:
                    tr = requests.post("https://api.openai.com/v1/audio/transcriptions", headers={"Authorization": f"Bearer {OPENAI_API_KEY}"}, files={"file": ("audio.mp3", af, "audio/mpeg")}, data={"model": "whisper-1", "response_format": "srt"}, timeout=180)
                if tr.ok and tr.text.strip():
                    srt = Path(work) / "captions.srt"
                    srt.write_text(tr.text, encoding="utf-8")
                    subtitle_filter = f",subtitles={srt.as_posix()}"
        except Exception:
            # Caption generation must not prevent exporting the edited video.
            subtitle_filter = ""

        vf = f"scale=trunc(iw*{zoom}/2)*2:trunc(ih*{zoom}/2)*2,crop=iw/{zoom}:ih/{zoom},setsar=1"
        if purple:
            vf += ",eq=saturation=1.12:contrast=1.04,colorbalance=rs=0.04:bs=0.06"
        vf += subtitle_filter
        cmd = ["ffmpeg", "-y", "-loglevel", "error", "-ss", str(start / 1000), "-i", str(video), "-t", str((end-start) / 1000)]
        audio_probe = subprocess.run(
            ["ffprobe", "-v", "error", "-select_streams", "a:0", "-show_entries", "stream=index", "-of", "csv=p=0", str(video)],
            capture_output=True, text=True, timeout=30
        )
        has_audio = bool(audio_probe.stdout.strip())
        if slow and has_audio:
            cmd += ["-filter_complex", f"[0:v]{vf},setpts=1.25*PTS[v];[0:a]atempo=0.8[a]", "-map", "[v]", "-map", "[a]"]
        elif slow:
            cmd += ["-vf", f"{vf},setpts=1.25*PTS", "-an"]
        else:
            cmd += ["-vf", vf, "-map", "0:v:0", "-map", "0:a:0?" ]
        cmd += ["-c:v", "libx264", "-preset", "veryfast", "-crf", "21"]
        if has_audio and not (slow and not has_audio):
            cmd += ["-c:a", "aac", "-b:a", "160k"]
        cmd += ["-movflags", "+faststart", str(output)]
        run(cmd, timeout=900)
        if not output.exists() or output.stat().st_size < 1024:
            raise HTTPException(500, "No se pudo generar el MP4 final.")
        return FileResponse(output, media_type="video/mp4", filename="AI-Editor-final.mp4", background=BackgroundTask(shutil.rmtree, work, ignore_errors=True))
    except HTTPException:
        shutil.rmtree(work, ignore_errors=True)
        raise
    except requests.RequestException as exc:
        shutil.rmtree(work, ignore_errors=True)
        raise HTTPException(502, f"Error con el servicio de IA: {exc}") from exc
    except Exception as exc:
        shutil.rmtree(work, ignore_errors=True)
        raise HTTPException(500, f"Falló el render automático: {exc}") from exc


@app.post("/subtitles-generate")
async def subtitles_generate(
    file: UploadFile = File(...),
    x_ai_editor_token: str = Header(default=""),
):
    """Extract speech from a short video and return synchronized SRT captions."""
    if not AI_EDITOR_TOKEN:
        raise HTTPException(503, "El administrador debe configurar AI_EDITOR_TOKEN.")
    if x_ai_editor_token != AI_EDITOR_TOKEN:
        raise HTTPException(401, "Token de acceso no válido.")
    if not OPENAI_API_KEY:
        raise HTTPException(503, "Falta OPENAI_API_KEY en el servidor.")
    if file.content_type not in {"video/mp4", "video/quicktime", "video/x-m4v", "application/octet-stream"}:
        raise HTTPException(415, "Usa un video MP4 o MOV.")

    work = tempfile.mkdtemp(prefix="aieditor-subtitles-")
    video = Path(work) / "source.mp4"
    audio = Path(work) / "speech.mp3"
    try:
        size = 0
        with video.open("wb") as dst:
            while chunk := await file.read(1024 * 1024):
                size += len(chunk)
                if size > MAX_BYTES:
                    raise HTTPException(413, "El video supera el límite de 500 MB.")
                dst.write(chunk)
        if size == 0:
            raise HTTPException(400, "El video está vacío.")
        duration = float(run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "default=noprint_wrappers=1:nokey=1", str(video)]))
        if duration <= 0 or duration > 1800:
            raise HTTPException(422, "Para generar subtítulos, el video debe durar como máximo 30 minutos.")
        run(["ffmpeg", "-y", "-loglevel", "error", "-i", str(video), "-vn", "-ac", "1", "-ar", "16000", "-b:a", "48k", str(audio)])
        if not audio.exists() or audio.stat().st_size < 1000:
            raise HTTPException(422, "No se encontró una pista de audio con voz en el video.")
        if audio.stat().st_size > 24 * 1024 * 1024:
            raise HTTPException(413, "El audio supera el límite de 24 MB para transcripción. Usa un video más corto.")
        with audio.open("rb") as af:
            response = requests.post(
                "https://api.openai.com/v1/audio/transcriptions",
                headers={"Authorization": f"Bearer {OPENAI_API_KEY}"},
                files={"file": ("speech.mp3", af, "audio/mpeg")},
                data={"model": "whisper-1", "response_format": "srt"},
                timeout=300,
            )
        response.raise_for_status()
        srt = response.text.strip()
        if not srt or "-->" not in srt:
            raise HTTPException(422, "No se detectó diálogo suficiente para crear subtítulos.")
        from fastapi.responses import Response
        return Response(content=srt + "\n", media_type="application/x-subrip; charset=utf-8", headers={"Content-Disposition": 'attachment; filename="AI-Editor-subtitles.srt"'})
    except HTTPException:
        raise
    except requests.RequestException as exc:
        detail = "No se pudo conectar con el servicio de transcripción."
        if getattr(exc, "response", None) is not None:
            try:
                detail = exc.response.json().get("error", {}).get("message") or detail
            except Exception:
                pass
        raise HTTPException(502, str(detail)[:500]) from exc
    except Exception as exc:
        raise HTTPException(500, f"Falló la generación de subtítulos: {exc}") from exc
    finally:
        shutil.rmtree(work, ignore_errors=True)


@app.post("/transition-export")
async def transition_export(
    files: list[UploadFile] = File(...),
    transition: str = Form("fade"),
    x_ai_editor_token: str = Header(default=""),
):
    """Render an ordered multi-clip sequence with real FFmpeg xfade transitions."""
    if not AI_EDITOR_TOKEN:
        raise HTTPException(503, "El administrador debe configurar AI_EDITOR_TOKEN.")
    if x_ai_editor_token != AI_EDITOR_TOKEN:
        raise HTTPException(401, "Token de acceso no válido.")
    if not 2 <= len(files) <= 8:
        raise HTTPException(400, "Selecciona entre 2 y 8 clips para aplicar transiciones.")
    transition_map = {"fade": "fade", "slide": "slideleft", "zoom": "zoomin", "smooth": "smoothleft"}
    xfade = transition_map.get(transition, "fade")
    work = tempfile.mkdtemp(prefix="aieditor-transitions-")
    output = Path(work) / "AI-Editor-transitions.mp4"
    try:
        paths = []
        durations = []
        total_bytes = 0
        for index, upload in enumerate(files):
            if upload.content_type not in {"video/mp4", "video/quicktime", "video/x-m4v", "application/octet-stream"}:
                raise HTTPException(415, "Todos los clips deben ser MP4 o MOV.")
            path = Path(work) / f"clip-{index}.mp4"
            with path.open("wb") as dst:
                while chunk := await upload.read(1024 * 1024):
                    total_bytes += len(chunk)
                    if total_bytes > MAX_BYTES:
                        raise HTTPException(413, "El total de clips supera el límite de 500 MB.")
                    dst.write(chunk)
            if path.stat().st_size == 0:
                raise HTTPException(400, f"El clip {index + 1} está vacío.")
            duration = float(run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "default=noprint_wrappers=1:nokey=1", str(path)]))
            if duration < 1.5 or duration > 1800:
                raise HTTPException(422, f"El clip {index + 1} debe durar entre 1.5 segundos y 30 minutos.")
            paths.append(path)
            durations.append(duration)

        transition_duration = 0.7
        if any(duration <= transition_duration for duration in durations):
            raise HTTPException(422, "Cada clip debe durar más de 0.7 segundos.")
        cmd = ["ffmpeg", "-y", "-loglevel", "error"]
        for path in paths:
            cmd += ["-i", str(path)]
        filters = []
        for i in range(len(paths)):
            filters.append(f"[{i}:v]setpts=PTS-STARTPTS,scale=1280:720:force_original_aspect_ratio=decrease,pad=1280:720:(ow-iw)/2:(oh-ih)/2,fps=30,format=yuv420p[v{i}]")
        previous = "v0"
        elapsed = durations[0]
        for i in range(1, len(paths)):
            offset = elapsed - transition_duration
            out_label = f"vx{i}"
            filters.append(f"[{previous}][v{i}]xfade=transition={xfade}:duration={transition_duration}:offset={offset:.3f}[{out_label}]")
            previous = out_label
            elapsed += durations[i] - transition_duration
        # Preserve and smoothly join source audio only when every clip contains audio.
        audio_present = []
        for path in paths:
            probe = subprocess.run(["ffprobe", "-v", "error", "-select_streams", "a:0", "-show_entries", "stream=index", "-of", "csv=p=0", str(path)], capture_output=True, text=True, timeout=30)
            audio_present.append(bool(probe.stdout.strip()))
        if all(audio_present):
            for i in range(len(paths)):
                filters.append(f"[{i}:a]aresample=async=1:first_pts=0[a{i}]")
            previous_audio = "a0"
            for i in range(1, len(paths)):
                out_audio = f"ax{i}"
                filters.append(f"[{previous_audio}][a{i}]acrossfade=d={transition_duration}:c1=tri:c2=tri[{out_audio}]")
                previous_audio = out_audio
            cmd += ["-filter_complex", ";".join(filters), "-map", f"[{previous}]", "-map", f"[{previous_audio}]"]
            cmd += ["-c:a", "aac", "-b:a", "160k"]
        else:
            cmd += ["-filter_complex", ";".join(filters), "-map", f"[{previous}]", "-an"]
        cmd += ["-c:v", "libx264", "-preset", "veryfast", "-crf", "21", "-movflags", "+faststart", str(output)]
        run(cmd, timeout=1200)
        if not output.exists() or output.stat().st_size < 1024:
            raise HTTPException(500, "No se pudo generar el MP4 con transiciones.")
        return FileResponse(output, media_type="video/mp4", filename="AI-Editor-transitions.mp4", background=BackgroundTask(shutil.rmtree, work, ignore_errors=True))
    except HTTPException:
        shutil.rmtree(work, ignore_errors=True)
        raise
    except Exception as exc:
        shutil.rmtree(work, ignore_errors=True)
        raise HTTPException(500, f"Falló el render de transiciones: {exc}") from exc


@app.post("/auto-montage")
async def auto_montage(
    files: list[UploadFile] = File(...),
    template: str = Form("social"),
    x_ai_editor_token: str = Header(default=""),
):
    """Build a template-based montage from 2-8 ordered clips using FFmpeg."""
    if not AI_EDITOR_TOKEN:
        raise HTTPException(503, "El administrador debe configurar AI_EDITOR_TOKEN.")
    if x_ai_editor_token != AI_EDITOR_TOKEN:
        raise HTTPException(401, "Token de acceso no válido.")
    if not 2 <= len(files) <= 8:
        raise HTTPException(400, "Selecciona entre 2 y 8 clips.")
    templates = {
        "social": ("scale=720:1280:force_original_aspect_ratio=increase,crop=720:1280", "veryfast", "20"),
        "cinematic": ("scale=1920:1080:force_original_aspect_ratio=decrease,pad=1920:1080:(ow-iw)/2:(oh-ih)/2,eq=contrast=1.08:saturation=1.12", "medium", "19"),
        "vlog": ("scale=1280:720:force_original_aspect_ratio=decrease,pad=1280:720:(ow-iw)/2:(oh-ih)/2,eq=brightness=0.015:saturation=1.08", "veryfast", "20"),
        "clean": ("scale=1280:720:force_original_aspect_ratio=decrease,pad=1280:720:(ow-iw)/2:(oh-ih)/2", "veryfast", "21"),
    }
    if template not in templates:
        raise HTTPException(422, "Plantilla no válida.")
    vf, preset, crf = templates[template]
    work = tempfile.mkdtemp(prefix="aieditor-montage-")
    output = Path(work) / "AI-Editor-auto-montage.mp4"
    try:
        paths, durations = [], []
        total_bytes = 0
        for index, upload in enumerate(files):
            if upload.content_type not in {"video/mp4", "video/quicktime", "video/x-m4v", "application/octet-stream"}:
                raise HTTPException(415, "Todos los clips deben ser MP4 o MOV.")
            path = Path(work) / f"clip-{index}.mp4"
            with path.open("wb") as dst:
                while chunk := await upload.read(1024 * 1024):
                    total_bytes += len(chunk)
                    if total_bytes > MAX_BYTES:
                        raise HTTPException(413, "El total de clips supera el límite de 500 MB.")
                    dst.write(chunk)
            if path.stat().st_size == 0:
                raise HTTPException(400, f"El clip {index + 1} está vacío.")
            duration = float(run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "default=noprint_wrappers=1:nokey=1", str(path)]))
            if duration < 1.5 or duration > 1800:
                raise HTTPException(422, f"El clip {index + 1} debe durar entre 1.5 segundos y 30 minutos.")
            paths.append(path); durations.append(duration)

        # Keep a short, consistent excerpt from each source clip for a punchy montage.
        segment = [min(d, 8.0) for d in durations]
        transition_duration = 0.45
        cmd = ["ffmpeg", "-y", "-loglevel", "error"]
        for path in paths: cmd += ["-i", str(path)]
        filters = []
        for i, length in enumerate(segment):
            filters.append(f"[{i}:v]trim=duration={length:.3f},setpts=PTS-STARTPTS,{vf},fps=30,format=yuv420p[v{i}]")
        previous = "v0"; elapsed = segment[0]
        for i in range(1, len(paths)):
            offset = elapsed - transition_duration
            label = f"mx{i}"
            filters.append(f"[{previous}][v{i}]xfade=transition=fade:duration={transition_duration}:offset={offset:.3f}[{label}]")
            previous = label; elapsed += segment[i] - transition_duration
        audio_present = []
        for path in paths:
            probe = subprocess.run(["ffprobe", "-v", "error", "-select_streams", "a:0", "-show_entries", "stream=index", "-of", "csv=p=0", str(path)], capture_output=True, text=True, timeout=30)
            audio_present.append(bool(probe.stdout.strip()))
        if all(audio_present):
            for i, length in enumerate(segment):
                filters.append(f"[{i}:a]atrim=duration={length:.3f},asetpts=PTS-STARTPTS,afade=t=in:st=0:d=0.15,afade=t=out:st={max(0.15,length-0.2):.3f}:d=0.2[a{i}]")
            previous_audio = "a0"
            for i in range(1, len(paths)):
                label = f"ma{i}"
                filters.append(f"[{previous_audio}][a{i}]acrossfade=d={transition_duration}:c1=tri:c2=tri[{label}]")
                previous_audio = label
            cmd += ["-filter_complex", ";".join(filters), "-map", f"[{previous}]", "-map", f"[{previous_audio}]", "-c:a", "aac", "-b:a", "160k"]
        else:
            cmd += ["-filter_complex", ";".join(filters), "-map", f"[{previous}]", "-an"]
        cmd += ["-c:v", "libx264", "-preset", preset, "-crf", crf, "-movflags", "+faststart", str(output)]
        run(cmd, timeout=1800)
        if not output.exists() or output.stat().st_size < 1024:
            raise HTTPException(500, "No se pudo generar el montaje automático.")
        return FileResponse(output, media_type="video/mp4", filename="AI-Editor-auto-montage.mp4", background=BackgroundTask(shutil.rmtree, work, ignore_errors=True))
    except HTTPException:
        shutil.rmtree(work, ignore_errors=True); raise
    except Exception as exc:
        shutil.rmtree(work, ignore_errors=True)
        raise HTTPException(500, f"Falló el montaje automático: {exc}") from exc


@app.post("/audio-mix")
async def audio_mix(
    video: UploadFile = File(...),
    music_files: list[UploadFile] = File(...),
    music_volume: float = Form(0.8),
    source_volume: float = Form(0.35),
    fade_in: float = Form(1.0),
    fade_out: float = Form(1.5),
    x_ai_editor_token: str = Header(default=""),
):
    """Mix one or more music layers with a video's original audio and render MP4."""
    if not AI_EDITOR_TOKEN:
        raise HTTPException(503, "El administrador debe configurar AI_EDITOR_TOKEN.")
    if x_ai_editor_token != AI_EDITOR_TOKEN:
        raise HTTPException(401, "Token de acceso no válido.")
    if not 1 <= len(music_files) <= 8:
        raise HTTPException(400, "Añade entre 1 y 8 pistas de música.")
    music_volume = max(0.0, min(2.0, float(music_volume)))
    source_volume = max(0.0, min(2.0, float(source_volume)))
    fade_in = max(0.0, min(10.0, float(fade_in)))
    fade_out = max(0.0, min(10.0, float(fade_out)))
    work = tempfile.mkdtemp(prefix="aieditor-audio-")
    output = Path(work) / "AI-Editor-audio-mix.mp4"
    try:
        video_path = Path(work) / "video.mp4"
        total_bytes = 0
        with video_path.open("wb") as dst:
            while chunk := await video.read(1024 * 1024):
                total_bytes += len(chunk)
                if total_bytes > MAX_BYTES:
                    raise HTTPException(413, "Los archivos superan el límite de 500 MB.")
                dst.write(chunk)
        if not video_path.exists() or video_path.stat().st_size == 0:
            raise HTTPException(400, "El video está vacío.")
        duration = float(run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "default=noprint_wrappers=1:nokey=1", str(video_path)]))
        if duration <= 0 or duration > 7200:
            raise HTTPException(422, "La duración del video debe ser de hasta 2 horas.")
        music_paths = []
        for i, upload in enumerate(music_files):
            content_type = (upload.content_type or "").lower()
            if not (content_type.startswith("audio/") or content_type in {"application/octet-stream", "video/mp4"}):
                raise HTTPException(415, f"La pista {i + 1} no parece ser un archivo de audio compatible.")
            path = Path(work) / f"music-{i}.audio"
            with path.open("wb") as dst:
                while chunk := await upload.read(1024 * 1024):
                    total_bytes += len(chunk)
                    if total_bytes > MAX_BYTES:
                        raise HTTPException(413, "El total de video y audio supera el límite de 500 MB.")
                    dst.write(chunk)
            if path.stat().st_size == 0:
                raise HTTPException(400, f"La pista {i + 1} está vacía.")
            music_paths.append(path)

        cmd = ["ffmpeg", "-y", "-loglevel", "error", "-i", str(video_path)]
        for path in music_paths:
            cmd += ["-stream_loop", "-1", "-i", str(path)]
        filters = []
        mix_labels = []
        has_source_audio = bool(run(["ffprobe", "-v", "error", "-select_streams", "a:0", "-show_entries", "stream=index", "-of", "csv=p=0", str(video_path)]))
        if has_source_audio:
            filters.append(f"[0:a]aresample=async=1:first_pts=0,volume={source_volume:.3f},atrim=duration={duration:.3f}[src]")
            mix_labels.append("[src]")
        for i in range(len(music_paths)):
            input_index = i + 1
            label = f"music{i}"
            fade_out_start = max(0.0, duration - fade_out)
            chain = f"[{input_index}:a]aresample=async=1,volume={music_volume:.3f},atrim=duration={duration:.3f},asetpts=PTS-STARTPTS"
            if fade_in > 0:
                chain += f",afade=t=in:st=0:d={min(fade_in, duration):.3f}"
            if fade_out > 0:
                chain += f",afade=t=out:st={fade_out_start:.3f}:d={min(fade_out, duration):.3f}"
            filters.append(chain + f"[{label}]")
            mix_labels.append(f"[{label}]")
        filters.append("".join(mix_labels) + f"amix=inputs={len(mix_labels)}:duration=first:dropout_transition=2:normalize=0,alimiter=limit=0.95[aout]")
        cmd += ["-filter_complex", ";".join(filters), "-map", "0:v:0", "-map", "[aout]", "-c:v", "copy", "-c:a", "aac", "-b:a", "192k", "-t", f"{duration:.3f}", "-movflags", "+faststart", str(output)]
        run(cmd, timeout=1200)
        if not output.exists() or output.stat().st_size < 1024:
            raise HTTPException(500, "No se pudo generar la mezcla de audio.")
        return FileResponse(output, media_type="video/mp4", filename="AI-Editor-audio-mix.mp4", background=BackgroundTask(shutil.rmtree, work, ignore_errors=True))
    except HTTPException:
        shutil.rmtree(work, ignore_errors=True)
        raise
    except Exception as exc:
        shutil.rmtree(work, ignore_errors=True)
        raise HTTPException(500, f"Falló la mezcla de audio: {exc}") from exc


@app.post("/voiceover")
async def voiceover(
    text: str = Form(...),
    voice: str = Form("alloy"),
    style: str = Form("Habla con claridad y naturalidad, como una narración audiovisual."),
    x_ai_editor_token: str = Header(default=""),
):
    """Generate an original Spanish narration MP3 using the server-side speech API."""
    if not AI_EDITOR_TOKEN:
        raise HTTPException(503, "El administrador debe configurar AI_EDITOR_TOKEN.")
    if x_ai_editor_token != AI_EDITOR_TOKEN:
        raise HTTPException(401, "Token de acceso no válido.")
    if not OPENAI_API_KEY:
        raise HTTPException(503, "Falta OPENAI_API_KEY en el servidor.")
    narration = (text or "").strip()
    if not narration:
        raise HTTPException(400, "Escribe el texto que quieres convertir en voz.")
    if len(narration) > 4000:
        raise HTTPException(413, "La narración no puede superar 4.000 caracteres.")
    allowed_voices = {"alloy", "ash", "ballad", "coral", "echo", "fable", "onyx", "nova", "sage", "shimmer"}
    selected_voice = voice if voice in allowed_voices else "alloy"
    instructions = (style or "").strip()[:500] or "Habla con claridad y naturalidad."
    try:
        response = requests.post(
            "https://api.openai.com/v1/audio/speech",
            headers={"Authorization": f"Bearer {OPENAI_API_KEY}", "Content-Type": "application/json"},
            json={"model": "gpt-4o-mini-tts", "voice": selected_voice, "input": narration, "instructions": instructions, "response_format": "mp3"},
            timeout=180,
        )
        response.raise_for_status()
        if not response.content or len(response.content) < 256:
            raise ValueError("El proveedor devolvió un audio vacío.")
        from fastapi.responses import Response
        return Response(content=response.content, media_type="audio/mpeg", headers={"Content-Disposition": 'attachment; filename="AI-Editor-voiceover.mp3"'})
    except requests.RequestException as exc:
        detail = "No se pudo generar la voz con el proveedor de IA."
        if getattr(exc, "response", None) is not None:
            try:
                detail = exc.response.json().get("error", {}).get("message", detail)
            except Exception:
                pass
        raise HTTPException(502, detail[:500]) from exc
    except ValueError as exc:
        raise HTTPException(502, str(exc)) from exc


@app.post("/sound-effect")
async def sound_effect(
    prompt: str = Form(...),
    duration_seconds: float = Form(5.0),
    loop: bool = Form(False),
    x_ai_editor_token: str = Header(default=""),
):
    """Generate an original sound effect; provider credentials remain server-side."""
    if not AI_EDITOR_TOKEN:
        raise HTTPException(503, "El administrador debe configurar AI_EDITOR_TOKEN.")
    if x_ai_editor_token != AI_EDITOR_TOKEN:
        raise HTTPException(401, "Token de acceso no válido.")
    if not ELEVENLABS_API_KEY:
        raise HTTPException(503, "El administrador debe configurar ELEVENLABS_API_KEY para habilitar efectos de sonido IA.")
    description = (prompt or "").strip()
    if not description:
        raise HTTPException(400, "Describe el efecto de sonido que quieres crear.")
    if len(description) > 500:
        raise HTTPException(413, "La descripción no puede superar 500 caracteres.")
    try:
        duration = max(0.5, min(30.0, float(duration_seconds)))
    except (TypeError, ValueError):
        raise HTTPException(422, "La duración debe estar entre 0,5 y 30 segundos.")
    # Seamless looping is supported by v2; v3 is used for normal effects and multi-event prompts.
    model_id = "eleven_text_to_sound_v2" if loop else "eleven_text_to_sound_v3"
    payload = {"text": description, "duration_seconds": duration, "prompt_influence": 0.55, "model_id": model_id}
    if loop:
        payload["loop"] = True
    try:
        response = requests.post(
            "https://api.elevenlabs.io/v1/sound-generation",
            params={"output_format": "mp3_44100_128"},
            headers={"xi-api-key": ELEVENLABS_API_KEY, "Content-Type": "application/json", "Accept": "audio/mpeg"},
            json=payload, timeout=180,
        )
        response.raise_for_status()
        if not response.content or len(response.content) < 256:
            raise ValueError("El proveedor devolvió un efecto vacío.")
        from fastapi.responses import Response
        return Response(content=response.content, media_type="audio/mpeg", headers={"Content-Disposition": 'attachment; filename="AI-Editor-sound-effect.mp3"'})
    except requests.RequestException as exc:
        detail = "No se pudo generar el efecto de sonido."
        if getattr(exc, "response", None) is not None:
            try:
                detail = exc.response.json().get("detail") or exc.response.json().get("message") or detail
            except Exception:
                pass
        raise HTTPException(502, str(detail)[:500]) from exc
    except ValueError as exc:
        raise HTTPException(502, str(exc)) from exc


@app.post("/video-effects")
async def video_effects(
    file: UploadFile = File(...),
    effect: str = Form("cinematic"),
    intensity: float = Form(0.5),
    x_ai_editor_token: str = Header(default=""),
):
    """Render a selected, allow-listed visual effect onto an uploaded video."""
    if not AI_EDITOR_TOKEN:
        raise HTTPException(503, "El administrador debe configurar AI_EDITOR_TOKEN.")
    if x_ai_editor_token != AI_EDITOR_TOKEN:
        raise HTTPException(401, "Token de acceso no válido.")
    if file.content_type not in {"video/mp4", "video/quicktime", "video/x-m4v", "application/octet-stream"}:
        raise HTTPException(415, "Usa un video MP4 o MOV.")
    filters = {
        "cinematic": lambda v: f"eq=contrast={1.0+0.22*v}:saturation={1.0+0.25*v}:brightness={0.015*v}, vignette=PI/5*{v}",
        "vintage": lambda v: f"eq=contrast={1.0+0.12*v}:saturation={1.0-0.42*v}:gamma_r={1.0+0.10*v}:gamma_b={1.0-0.08*v}, vignette=PI/4*{v}",
        "black_white": lambda v: f"hue=s=0,eq=contrast={1.0+0.2*v}",
        "vivid": lambda v: f"eq=contrast={1.0+0.12*v}:saturation={1.0+0.85*v}:gamma={1.0+0.04*v}",
        "soft_blur": lambda v: f"gblur=sigma={0.3+2.2*v}",
        "sharpen": lambda v: f"unsharp=5:5:{0.3+1.7*v}:5:5:0.0",
        "warm": lambda v: f"colorbalance=rs={0.03+0.18*v}:gs={0.02*v}:bs={-0.03-0.15*v},eq=saturation={1.0+0.15*v}",
        "cool": lambda v: f"colorbalance=rs={-0.03-0.15*v}:gs={0.01*v}:bs={0.03+0.18*v},eq=saturation={1.0+0.1*v}",
    }
    if effect not in filters:
        raise HTTPException(422, "Efecto no reconocido.")
    try:
        strength = max(0.0, min(1.0, float(intensity)))
    except (TypeError, ValueError):
        raise HTTPException(422, "La intensidad debe estar entre 0 y 1.")
    work = tempfile.mkdtemp(prefix="aieditor-effects-")
    source = Path(work) / "source.mp4"
    output = Path(work) / "AI-Editor-effects.mp4"
    try:
        size = 0
        with source.open("wb") as dst:
            while chunk := await file.read(1024 * 1024):
                size += len(chunk)
                if size > MAX_BYTES:
                    raise HTTPException(413, "El video supera el límite de 500 MB.")
                dst.write(chunk)
        if not size:
            raise HTTPException(400, "El video está vacío.")
        duration = float(run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "default=noprint_wrappers=1:nokey=1", str(source)]))
        if duration <= 0 or duration > 7200:
            raise HTTPException(422, "La duración máxima permitida es de 2 horas.")
        vf = filters[effect](strength)
        run(["ffmpeg", "-y", "-loglevel", "error", "-i", str(source), "-vf", vf, "-map", "0:v:0", "-map", "0:a:0?", "-c:v", "libx264", "-preset", "veryfast", "-crf", "21", "-c:a", "aac", "-b:a", "160k", "-movflags", "+faststart", str(output)], timeout=1200)
        if not output.exists() or output.stat().st_size < 1024:
            raise HTTPException(500, "No se pudo generar el video con efectos.")
        return FileResponse(output, media_type="video/mp4", filename="AI-Editor-effects.mp4", background=BackgroundTask(shutil.rmtree, work, ignore_errors=True))
    except HTTPException:
        shutil.rmtree(work, ignore_errors=True)
        raise
    except Exception as exc:
        shutil.rmtree(work, ignore_errors=True)
        raise HTTPException(500, f"Falló la aplicación de efectos: {exc}") from exc


@app.post("/color-correction")
async def color_correction(
    file: UploadFile = File(...),
    intensity: float = Form(0.75),
    x_ai_editor_token: str = Header(default=""),
):
    """Use vision AI to inspect sampled frames, then render a restrained color correction."""
    if not AI_EDITOR_TOKEN:
        raise HTTPException(503, "El administrador debe configurar AI_EDITOR_TOKEN.")
    if x_ai_editor_token != AI_EDITOR_TOKEN:
        raise HTTPException(401, "Token de acceso no válido.")
    if not OPENAI_API_KEY:
        raise HTTPException(503, "El administrador debe configurar OPENAI_API_KEY para la corrección con IA.")
    if file.content_type not in {"video/mp4", "video/quicktime", "video/x-m4v", "application/octet-stream"}:
        raise HTTPException(415, "Usa un video MP4 o MOV.")
    try:
        strength = max(0.0, min(1.0, float(intensity)))
    except (TypeError, ValueError):
        raise HTTPException(422, "La intensidad debe estar entre 0 y 1.")

    work = tempfile.mkdtemp(prefix="aieditor-color-")
    source = Path(work) / "source.mp4"
    output = Path(work) / "AI-Editor-color-corrected.mp4"
    try:
        size = 0
        with source.open("wb") as dst:
            while chunk := await file.read(1024 * 1024):
                size += len(chunk)
                if size > MAX_BYTES:
                    raise HTTPException(413, "El video supera el límite de 500 MB.")
                dst.write(chunk)
        if not size:
            raise HTTPException(400, "El video está vacío.")
        duration = float(run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "default=noprint_wrappers=1:nokey=1", str(source)]))
        if duration <= 0 or duration > 7200:
            raise HTTPException(422, "La duración máxima permitida es de 2 horas.")

        frames = []
        for i in range(min(6, max(3, int(duration / 12) + 1))):
            at = min(max(0.1, duration * (i + 0.5) / min(6, max(3, int(duration / 12) + 1))), max(0.1, duration - 0.1))
            frame = Path(work) / f"color-frame-{i}.jpg"
            run(["ffmpeg", "-y", "-loglevel", "error", "-ss", str(at), "-i", str(source), "-frames:v", "1", "-vf", "scale=640:-2:force_original_aspect_ratio=decrease", "-q:v", "6", str(frame)])
            if frame.exists():
                encoded = base64.b64encode(frame.read_bytes()).decode("ascii")
                frames.append({"type": "image_url", "image_url": {"url": f"data:image/jpeg;base64,{encoded}", "detail": "low"}})
        if len(frames) < 2:
            raise HTTPException(422, "No se pudieron analizar suficientes fotogramas.")

        system = ("You are a professional colorist. Analyze the supplied video frames and return ONLY valid JSON with "
                  "brightness (-0.12..0.12), contrast (0.85..1.25), saturation (0.65..1.35), gamma (0.85..1.15), "
                  "warmth (-0.12..0.12), and explanation (Spanish, <=180 chars). Diagnose exposure, white balance and "
                  "color cast. Prefer subtle, natural corrections; do not invent details. Return neutral values when footage is already balanced.")
        response = requests.post(
            "https://api.openai.com/v1/chat/completions",
            headers={"Authorization": f"Bearer {OPENAI_API_KEY}", "Content-Type": "application/json"},
            json={"model": MODEL, "temperature": 0.1, "response_format": {"type": "json_object"},
                  "messages": [{"role": "system", "content": system},
                              {"role": "user", "content": [{"type": "text", "text": "Analyze these chronological video frames for natural color correction."}] + frames}]},
            timeout=120,
        )
        response.raise_for_status()
        content = response.json()["choices"][0]["message"]["content"]
        correction = json.loads(content)
        def bounded(key, default, low, high):
            try:
                value = float(correction.get(key, default))
            except (TypeError, ValueError):
                value = default
            return max(low, min(high, value))
        brightness = bounded("brightness", 0.0, -0.12, 0.12) * strength
        contrast = 1.0 + (bounded("contrast", 1.0, 0.85, 1.25) - 1.0) * strength
        saturation = 1.0 + (bounded("saturation", 1.0, 0.65, 1.35) - 1.0) * strength
        gamma = 1.0 + (bounded("gamma", 1.0, 0.85, 1.15) - 1.0) * strength
        warmth = bounded("warmth", 0.0, -0.12, 0.12) * strength
        vf = f"eq=brightness={brightness:.4f}:contrast={contrast:.4f}:saturation={saturation:.4f}:gamma={gamma:.4f},colorbalance=rs={warmth:.4f}:bs={-warmth:.4f}"
        run(["ffmpeg", "-y", "-loglevel", "error", "-i", str(source), "-vf", vf, "-map", "0:v:0", "-map", "0:a:0?", "-c:v", "libx264", "-preset", "veryfast", "-crf", "21", "-c:a", "aac", "-b:a", "160k", "-movflags", "+faststart", str(output)], timeout=1200)
        if not output.exists() or output.stat().st_size < 1024:
            raise HTTPException(500, "No se pudo generar el video corregido.")
        return FileResponse(output, media_type="video/mp4", filename="AI-Editor-color-corrected.mp4", background=BackgroundTask(shutil.rmtree, work, ignore_errors=True))
    except requests.RequestException as exc:
        shutil.rmtree(work, ignore_errors=True)
        raise HTTPException(502, "El servicio de análisis de color no está disponible.") from exc
    except HTTPException:
        shutil.rmtree(work, ignore_errors=True)
        raise
    except Exception as exc:
        shutil.rmtree(work, ignore_errors=True)
        raise HTTPException(500, f"Falló la corrección de color: {exc}") from exc


@app.post("/background-remove")
async def background_remove(
    file: UploadFile = File(...),
    background: str = Form("blur"),
    x_ai_editor_token: str = Header(default=""),
):
    """Remove a video's foreground background using rembg segmentation and render a new MP4."""
    if not AI_EDITOR_TOKEN:
        raise HTTPException(503, "El administrador debe configurar AI_EDITOR_TOKEN.")
    if x_ai_editor_token != AI_EDITOR_TOKEN:
        raise HTTPException(401, "Token de acceso no válido.")
    if file.content_type not in {"video/mp4", "video/quicktime", "video/x-m4v", "application/octet-stream"}:
        raise HTTPException(415, "Usa un video MP4 o MOV.")
    allowed_backgrounds = {"blur", "green", "blue", "black", "white"}
    if background not in allowed_backgrounds:
        raise HTTPException(422, "Fondo no reconocido.")
    work = tempfile.mkdtemp(prefix="aieditor-bgremove-")
    source = Path(work) / "source.mp4"
    frames_dir = Path(work) / "frames"
    output = Path(work) / "AI-Editor-background-removed.mp4"
    frames_dir.mkdir()
    try:
        size = 0
        with source.open("wb") as dst:
            while chunk := await file.read(1024 * 1024):
                size += len(chunk)
                if size > MAX_BYTES:
                    raise HTTPException(413, "El video supera el límite de 500 MB.")
                dst.write(chunk)
        if not size:
            raise HTTPException(400, "El video está vacío.")
        duration = float(run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "default=noprint_wrappers=1:nokey=1", str(source)]))
        if duration <= 0 or duration > 60:
            raise HTTPException(422, "Para la eliminación de fondo, usa videos de hasta 60 segundos.")
        try:
            from rembg import new_session, remove
            from PIL import Image, ImageFilter
        except ImportError as exc:
            raise HTTPException(503, "El backend no tiene instalado rembg[cpu] y Pillow. Reinstala requirements.txt.") from exc
        fps = 12
        run(["ffmpeg", "-y", "-loglevel", "error", "-i", str(source), "-vf", f"fps={fps},scale=720:-2:force_original_aspect_ratio=decrease", "-q:v", "2", str(frames_dir / "%06d.jpg")], timeout=300)
        frame_paths = sorted(frames_dir.glob("*.jpg"))
        if not frame_paths:
            raise HTTPException(422, "No se pudieron extraer fotogramas del video.")
        if len(frame_paths) > 720:
            raise HTTPException(422, "El video genera demasiados fotogramas; reduce su duración.")
        session = new_session("u2net")
        colors = {"green": (0, 220, 90), "blue": (20, 90, 220), "black": (0, 0, 0), "white": (255, 255, 255)}
        for index, frame_path in enumerate(frame_paths, start=1):
            with Image.open(frame_path) as original:
                original = original.convert("RGB")
                rgba = remove(original, session=session, alpha_matting=False).convert("RGBA")
                if background == "blur":
                    base = original.filter(ImageFilter.GaussianBlur(radius=max(8, original.width // 24))).convert("RGBA")
                    # Darken the blurred plate slightly so the segmented subject remains clear.
                    shade = Image.new("RGBA", base.size, (0, 0, 0, 55))
                    base = Image.alpha_composite(base, shade)
                else:
                    base = Image.new("RGBA", rgba.size, colors[background] + (255,))
                base.alpha_composite(rgba)
                rendered = base.convert("RGB")
                rendered.save(frame_path.with_suffix(".png"), format="PNG", optimize=True)
            frame_path.unlink(missing_ok=True)
        pattern = str(frames_dir / "%06d.png")
        run(["ffmpeg", "-y", "-loglevel", "error", "-framerate", str(fps), "-i", pattern, "-i", str(source), "-map", "0:v:0", "-map", "1:a:0?", "-c:v", "libx264", "-preset", "veryfast", "-crf", "22", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "160k", "-shortest", "-movflags", "+faststart", str(output)], timeout=1200)
        if not output.exists() or output.stat().st_size < 1024:
            raise HTTPException(500, "No se pudo generar el video con el fondo nuevo.")
        return FileResponse(output, media_type="video/mp4", filename="AI-Editor-background-removed.mp4", background=BackgroundTask(shutil.rmtree, work, ignore_errors=True))
    except HTTPException:
        shutil.rmtree(work, ignore_errors=True)
        raise
    except Exception as exc:
        shutil.rmtree(work, ignore_errors=True)
        raise HTTPException(500, f"Falló la eliminación de fondo: {str(exc)[:400]}") from exc


@app.post("/music-generate")
async def music_generate(
    prompt: str = Form(...),
    duration_seconds: int = Form(30),
    instrumental: bool = Form(True),
    x_ai_editor_token: str = Header(default=""),
):
    """Generate an original music bed; provider credentials remain server-side."""
    if not AI_EDITOR_TOKEN:
        raise HTTPException(503, "El administrador debe configurar AI_EDITOR_TOKEN.")
    if x_ai_editor_token != AI_EDITOR_TOKEN:
        raise HTTPException(401, "Token de acceso no válido.")
    if not ELEVENLABS_API_KEY:
        raise HTTPException(503, "El administrador debe configurar ELEVENLABS_API_KEY para habilitar música IA.")
    description = (prompt or "").strip()
    if not description:
        raise HTTPException(400, "Describe el estilo de música que quieres crear.")
    if len(description) > 1000:
        raise HTTPException(413, "La descripción no puede superar 1000 caracteres.")
    try:
        duration = max(3, min(120, int(duration_seconds)))
    except (TypeError, ValueError):
        raise HTTPException(422, "La duración debe estar entre 3 y 120 segundos.")
    payload = {
        "prompt": description,
        "music_length_ms": duration * 1000,
        "model_id": "music_v2_5",
        "force_instrumental": bool(instrumental),
    }
    try:
        response = requests.post(
            "https://api.elevenlabs.io/v1/music",
            params={"output_format": "mp3_44100_128"},
            headers={"xi-api-key": ELEVENLABS_API_KEY, "Content-Type": "application/json", "Accept": "audio/mpeg"},
            json=payload, timeout=600,
        )
        response.raise_for_status()
        if not response.content or len(response.content) < 1024:
            raise ValueError("El proveedor devolvió un archivo de música vacío o incompleto.")
        from fastapi.responses import Response
        return Response(content=response.content, media_type="audio/mpeg", headers={"Content-Disposition": 'attachment; filename="AI-Editor-music.mp3"'})
    except requests.RequestException as exc:
        detail = "No se pudo generar la música."
        if getattr(exc, "response", None) is not None:
            try:
                detail = exc.response.json().get("detail") or exc.response.json().get("message") or detail
            except Exception:
                pass
        raise HTTPException(502, str(detail)[:500]) from exc
    except ValueError as exc:
        raise HTTPException(502, str(exc)) from exc


@app.post("/object-tracking")
async def object_tracking(
    file: UploadFile = File(...),
    x: float = Form(...),
    y: float = Form(...),
    width: float = Form(...),
    height: float = Form(...),
    x_ai_editor_token: str = Header(default=""),
):
    """Track a user-selected normalized bounding box and render an annotated MP4."""
    if not AI_EDITOR_TOKEN:
        raise HTTPException(503, "El administrador debe configurar AI_EDITOR_TOKEN.")
    if x_ai_editor_token != AI_EDITOR_TOKEN:
        raise HTTPException(401, "Token de acceso no válido.")
    if file.content_type not in {"video/mp4", "video/quicktime", "video/x-m4v", "application/octet-stream"}:
        raise HTTPException(415, "Usa un video MP4 o MOV.")
    if not all(0.0 <= value <= 1.0 for value in (x, y, width, height)) or width <= 0 or height <= 0 or x + width > 1 or y + height > 1:
        raise HTTPException(422, "La selección del objeto no es válida. Usa coordenadas normalizadas entre 0 y 1.")

    work = tempfile.mkdtemp(prefix="aieditor-track-")
    source = Path(work) / "source.mp4"
    silent = Path(work) / "tracked-silent.mp4"
    output = Path(work) / "AI-Editor-tracked.mp4"
    try:
        size = 0
        with source.open("wb") as dst:
            while chunk := await file.read(1024 * 1024):
                size += len(chunk)
                if size > MAX_BYTES:
                    raise HTTPException(413, "El video supera el límite de 500 MB.")
                dst.write(chunk)
        if not size:
            raise HTTPException(400, "El video está vacío.")

        try:
            import cv2
            import numpy as np
        except ImportError as exc:
            raise HTTPException(503, "El seguimiento requiere opencv-contrib-python-headless en el backend.") from exc

        cap = cv2.VideoCapture(str(source))
        if not cap.isOpened():
            raise HTTPException(422, "No se pudo abrir el video.")
        fps = float(cap.get(cv2.CAP_PROP_FPS) or 30.0)
        if not math.isfinite(fps) or fps <= 0:
            fps = 30.0
        frame_w = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH))
        frame_h = int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
        total_frames = int(cap.get(cv2.CAP_PROP_FRAME_COUNT))
        if frame_w < 2 or frame_h < 2 or total_frames <= 0 or total_frames / fps > 7200:
            cap.release()
            raise HTTPException(422, "El video tiene dimensiones o duración no compatibles.")

        first_ok, first = cap.read()
        if not first_ok:
            cap.release()
            raise HTTPException(422, "No se pudo leer el primer fotograma.")
        bx = max(0, min(int(x * frame_w), frame_w - 1))
        by = max(0, min(int(y * frame_h), frame_h - 1))
        bw = min(max(2, int(width * frame_w)), frame_w - bx)
        bh = min(max(2, int(height * frame_h)), frame_h - by)
        tracker = None
        for factory in (
            getattr(getattr(cv2, "legacy", None), "TrackerCSRT_create", None),
            getattr(cv2, "TrackerCSRT_create", None),
            getattr(getattr(cv2, "legacy", None), "TrackerKCF_create", None),
            getattr(cv2, "TrackerKCF_create", None),
        ):
            if factory:
                tracker = factory()
                break
        if tracker is None:
            cap.release()
            raise HTTPException(503, "No hay un tracker CSRT/KCF disponible. Instala opencv-contrib-python-headless.")
        tracker.init(first, (bx, by, bw, bh))

        writer = cv2.VideoWriter(str(silent), cv2.VideoWriter_fourcc(*"mp4v"), fps, (frame_w, frame_h))
        if not writer.isOpened():
            cap.release()
            raise HTTPException(500, "No se pudo iniciar el renderizado del seguimiento.")
        tracked = 1
        lost = 0
        # Keep the first frame: the tracker is initialized on it, so dropping it
        # would shift the rendered video one frame ahead of the original audio.
        cv2.rectangle(first, (bx, by), (min(frame_w - 1, bx + bw), min(frame_h - 1, by + bh)), (0, 220, 255), max(2, frame_w // 500))
        cv2.putText(first, "TRACKING", (bx, max(24, by - 10)), cv2.FONT_HERSHEY_SIMPLEX, max(0.6, frame_w / 1600), (0, 220, 255), 2, cv2.LINE_AA)
        writer.write(first)
        try:
            while True:
                ok, frame = cap.read()
                if not ok:
                    break
                found, box = tracker.update(frame)
                if found:
                    tx, ty, tw, th = [int(v) for v in box]
                    tx = max(0, min(tx, frame_w - 1)); ty = max(0, min(ty, frame_h - 1))
                    tw = max(1, min(tw, frame_w - tx)); th = max(1, min(th, frame_h - ty))
                    cv2.rectangle(frame, (tx, ty), (tx + tw, ty + th), (0, 220, 255), max(2, frame_w // 500))
                    cv2.putText(frame, "TRACKING", (tx, max(24, ty - 10)), cv2.FONT_HERSHEY_SIMPLEX, max(0.6, frame_w / 1600), (0, 220, 255), 2, cv2.LINE_AA)
                    tracked += 1
                else:
                    lost += 1
                    cv2.putText(frame, "OBJECT LOST", (24, 48), cv2.FONT_HERSHEY_SIMPLEX, 1.0, (0, 80, 255), 2, cv2.LINE_AA)
                writer.write(frame)
        finally:
            cap.release()
            writer.release()

        run(["ffmpeg", "-y", "-loglevel", "error", "-i", str(silent), "-i", str(source), "-map", "0:v:0", "-map", "1:a?", "-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-c:a", "aac", "-b:a", "192k", "-shortest", "-movflags", "+faststart", str(output)], timeout=1800)
        if not output.exists() or output.stat().st_size < 1024:
            raise HTTPException(500, "No se pudo generar el video con seguimiento.")
        return FileResponse(str(output), media_type="video/mp4", filename="AI-Editor-tracked.mp4", background=BackgroundTask(shutil.rmtree, work, ignore_errors=True))
    except HTTPException:
        shutil.rmtree(work, ignore_errors=True)
        raise
    except Exception as exc:
        shutil.rmtree(work, ignore_errors=True)
        raise HTTPException(422, f"Error durante el seguimiento: {str(exc)[:500]}") from exc
