from fastapi.testclient import TestClient

import main

client = TestClient(main.app)


def test_health_reports_runtime_capabilities_without_secrets(monkeypatch):
    monkeypatch.setattr(main, "OPENAI_API_KEY", "secret-key")
    monkeypatch.setattr(main, "AI_EDITOR_TOKEN", "secret-token")
    response = client.get("/health")
    assert response.status_code == 200
    body = response.json()
    assert body["ok"] is True
    assert body["version"] == "2.2.0"
    assert body["model_configured"] is True
    assert body["access_token_configured"] is True
    assert "secret-key" not in response.text
    assert "secret-token" not in response.text
    assert "ffmpeg_available" in body
    assert "ffprobe_available" in body
    assert "object_tracking_available" in body
    assert "background_removal_available" in body


def test_protected_endpoint_rejects_wrong_token_before_processing(monkeypatch):
    monkeypatch.setattr(main, "AI_EDITOR_TOKEN", "expected-token")
    response = client.post(
        "/object-tracking",
        headers={"X-AI-Editor-Token": "wrong-token"},
        data={"x": "0.1", "y": "0.1", "width": "0.2", "height": "0.2"},
        files={"file": ("sample.mp4", b"not-a-real-video", "video/mp4")},
    )
    assert response.status_code == 401
    assert response.json()["detail"] == "Token de acceso no válido."


def test_protected_endpoint_requires_server_token_configuration(monkeypatch):
    monkeypatch.setattr(main, "AI_EDITOR_TOKEN", "")
    response = client.post(
        "/color-correction",
        data={"intensity": "0.5"},
        files={"file": ("sample.mp4", b"not-a-real-video", "video/mp4")},
    )
    assert response.status_code == 503


def test_openapi_contains_android_client_routes_and_multipart_fields():
    schema = client.get("/openapi.json").json()
    expected = {
        "/analyze", "/auto-edit", "/subtitles-generate", "/transition-export",
        "/auto-montage", "/audio-mix", "/voiceover", "/sound-effect",
        "/video-effects", "/color-correction", "/background-remove",
        "/music-generate", "/object-tracking",
    }
    assert expected.issubset(set(schema["paths"]))
    tracking = schema["paths"]["/object-tracking"]["post"]["requestBody"]
    assert tracking["content"]["multipart/form-data"]["schema"]["$ref"].startswith("#/components/schemas/")
    ref = tracking["content"]["multipart/form-data"]["schema"]["$ref"].split("/")[-1]
    required = set(schema["components"]["schemas"][ref].get("required", []))
    assert {"file", "x", "y", "width", "height"}.issubset(required)
