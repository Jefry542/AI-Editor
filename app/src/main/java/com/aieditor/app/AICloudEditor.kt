package com.aieditor.app

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Calls the user's own HTTPS AI backend. Provider credentials stay on that server, never in the APK. */
data class AICloudEditResult(
    val startMs: Long,
    val endMs: Long,
    val title: String,
    val zoom: Float,
    val rotation: Float,
    val slowMotion: Boolean,
    val purpleLook: Boolean,
    val quality: String,
    val explanation: String,
    val confidence: Float
)

object AICloudEditor {
    fun analyze(
        context: Context,
        videoUri: Uri,
        backendUrl: String,
        accessToken: String,
        instruction: String
    ): AICloudEditResult {
        require(backendUrl.startsWith("https://", ignoreCase = true)) {
            "El servidor debe usar HTTPS para proteger tu video y tu conexión."
        }
        val endpoint = backendUrl.trim().trimEnd('/') + "/analyze"
        val temp = File.createTempFile("aieditor-upload-", ".mp4", context.cacheDir)
        try {
            context.contentResolver.openInputStream(videoUri).use { input ->
                requireNotNull(input) { "No se pudo abrir el video seleccionado." }
                temp.outputStream().buffered().use { output -> input.copyTo(output) }
            }
            require(temp.length() in 1..(500L * 1024L * 1024L)) {
                "El video está vacío o supera el límite de 500 MB del servidor AI-Editor."
            }
            val boundary = "----AIEditor${UUID.randomUUID().toString().replace("-", "")}"
            val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 30_000
                readTimeout = 180_000
                doOutput = true
                doInput = true
                useCaches = false
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                setRequestProperty("Accept", "application/json")
                if (accessToken.isNotBlank()) setRequestProperty("X-AI-Editor-Token", accessToken.trim())
            }
            try {
                BufferedOutputStream(connection.outputStream).use { out ->
                    val writeField: (String, String) -> Unit = { name, value ->
                        out.write("--$boundary\r\n".toByteArray())
                        out.write("Content-Disposition: form-data; name=\"$name\"\r\n\r\n".toByteArray())
                        out.write(value.toByteArray(Charsets.UTF_8))
                        out.write("\r\n".toByteArray())
                    }
                    writeField("instruction", instruction)
                    out.write("--$boundary\r\n".toByteArray())
                    out.write("Content-Disposition: form-data; name=\"file\"; filename=\"video.mp4\"\r\n".toByteArray())
                    out.write("Content-Type: video/mp4\r\n\r\n".toByteArray())
                    temp.inputStream().buffered().use { it.copyTo(out) }
                    out.write("\r\n--$boundary--\r\n".toByteArray())
                    out.flush()
                }
                val status = connection.responseCode
                val responseText = (if (status in 200..299) connection.inputStream else connection.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (status !in 200..299) {
                    val detail = runCatching { JSONObject(responseText).optString("detail") }.getOrNull()
                    throw IllegalStateException(detail?.takeIf { it.isNotBlank() } ?: "El servidor AI devolvió HTTP $status.")
                }
                val json = JSONObject(responseText)
                val start = json.optLong("start_ms", 0L).coerceAtLeast(0L)
                val end = json.optLong("end_ms", 0L)
                require(end > start) { "La IA devolvió un recorte no válido." }
                return AICloudEditResult(
                    startMs = start,
                    endMs = end,
                    title = json.optString("title", "VIDEO EDITADO POR IA").take(80),
                    zoom = json.optDouble("zoom", 1.0).toFloat().coerceIn(1f, 2f),
                    rotation = json.optDouble("rotation", 0.0).toFloat().coerceIn(-180f, 180f),
                    slowMotion = json.optBoolean("slow_motion", false),
                    purpleLook = json.optBoolean("purple_look", false),
                    quality = json.optString("quality", "1080p").let { if (it in listOf("720p", "1080p", "4K")) it else "1080p" },
                    explanation = json.optString("explanation", "La IA analizó los fotogramas y preparó una edición."),
                    confidence = json.optDouble("confidence", 0.0).toFloat().coerceIn(0f, 1f)
                )
            } finally {
                connection.disconnect()
            }
        } finally {
            temp.delete()
        }
    }
    /** Uploads the source video to /auto-edit and downloads the finished MP4. */
    fun autoEdit(
        context: Context,
        videoUri: Uri,
        backendUrl: String,
        accessToken: String,
        instruction: String
    ): File {
        require(backendUrl.startsWith("https://", ignoreCase = true)) {
            "El servidor debe usar HTTPS para proteger tu video y tu conexión."
        }
        val endpoint = backendUrl.trim().trimEnd('/') + "/auto-edit"
        val source = File.createTempFile("aieditor-source-", ".mp4", context.cacheDir)
        val result = File.createTempFile("aieditor-final-", ".mp4", context.cacheDir)
        try {
            context.contentResolver.openInputStream(videoUri).use { input ->
                requireNotNull(input) { "No se pudo abrir el video seleccionado." }
                source.outputStream().buffered().use { output -> input.copyTo(output) }
            }
            require(source.length() in 1..(500L * 1024L * 1024L)) {
                "El video está vacío o supera el límite de 500 MB del servidor AI-Editor."
            }
            val boundary = "----AIEditor${UUID.randomUUID().toString().replace("-", "") }"
            val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 30_000
                readTimeout = 900_000
                doOutput = true
                doInput = true
                useCaches = false
                setChunkedStreamingMode(1024 * 1024)
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                setRequestProperty("Accept", "video/mp4, application/json")
                if (accessToken.isNotBlank()) setRequestProperty("X-AI-Editor-Token", accessToken.trim())
            }
            try {
                BufferedOutputStream(connection.outputStream).use { out ->
                    out.write("--$boundary\r\n".toByteArray())
                    out.write("Content-Disposition: form-data; name=\"instruction\"\r\n\r\n".toByteArray())
                    out.write(instruction.toByteArray(Charsets.UTF_8))
                    out.write("\r\n--$boundary\r\n".toByteArray())
                    out.write("Content-Disposition: form-data; name=\"file\"; filename=\"video.mp4\"\r\n".toByteArray())
                    out.write("Content-Type: video/mp4\r\n\r\n".toByteArray())
                    source.inputStream().buffered().use { it.copyTo(out) }
                    out.write("\r\n--$boundary--\r\n".toByteArray())
                    out.flush()
                }
                val status = connection.responseCode
                if (status !in 200..299) {
                    val errorText = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val detail = runCatching { JSONObject(errorText).optString("detail") }.getOrNull()
                    throw IllegalStateException(detail?.takeIf { it.isNotBlank() } ?: "El servidor AI devolvió HTTP $status.")
                }
                val mime = connection.contentType.orEmpty()
                require(mime.contains("video/mp4", ignoreCase = true) || mime.contains("application/octet-stream", ignoreCase = true)) {
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    val detail = runCatching { JSONObject(body).optString("detail") }.getOrNull()
                    detail?.takeIf { it.isNotBlank() } ?: "El servidor no devolvió un archivo MP4 válido."
                }
                connection.inputStream.use { input -> result.outputStream().buffered().use { output -> input.copyTo(output) } }
                require(result.length() > 1024L) { "El MP4 recibido está vacío o incompleto." }
                return result
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            result.delete()
            throw e
        } finally {
            source.delete()
        }
    }


    /** Uploads a video and up to eight music tracks for a real FFmpeg audio mix. */
    fun audioMixExport(
        context: Context,
        videoUri: Uri,
        musicUris: List<Uri>,
        backendUrl: String,
        accessToken: String,
        musicVolume: Float,
        sourceVolume: Float,
        fadeInSeconds: Float,
        fadeOutSeconds: Float
    ): File {
        require(backendUrl.startsWith("https://", ignoreCase = true)) { "El servidor debe usar HTTPS." }
        require(musicUris.size in 1..8) { "Añade entre 1 y 8 pistas de música." }
        val boundary = "----AIEditor${UUID.randomUUID().toString().replace("-", "") }"
        val result = File.createTempFile("aieditor-audio-mix-", ".mp4", context.cacheDir)
        val temps = mutableListOf<File>()
        val connection = (URL(backendUrl.trim().trimEnd('/') + "/audio-mix").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 30_000
            readTimeout = 1_200_000
            doOutput = true
            doInput = true
            useCaches = false
            setChunkedStreamingMode(1024 * 1024)
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("Accept", "video/mp4, application/json")
            setRequestProperty("X-AI-Editor-Token", accessToken.trim())
        }
        try {
            fun writeField(out: BufferedOutputStream, name: String, value: String) {
                out.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray())
            }
            BufferedOutputStream(connection.outputStream).use { out ->
                writeField(out, "music_volume", musicVolume.coerceIn(0f, 2f).toString())
                writeField(out, "source_volume", sourceVolume.coerceIn(0f, 2f).toString())
                writeField(out, "fade_in", fadeInSeconds.coerceIn(0f, 10f).toString())
                writeField(out, "fade_out", fadeOutSeconds.coerceIn(0f, 10f).toString())
                fun uploadPart(name: String, filename: String, uri: Uri) {
                    val temp = File.createTempFile("aieditor-audio-part-", ".bin", context.cacheDir)
                    temps += temp
                    context.contentResolver.openInputStream(uri).use { input ->
                        requireNotNull(input) { "No se pudo abrir $filename." }
                        temp.outputStream().buffered().use { input.copyTo(it) }
                    }
                    require(temp.length() in 1..(500L * 1024L * 1024L)) { "$filename está vacío o supera el límite permitido." }
                    out.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"; filename=\"$filename\"\r\nContent-Type: application/octet-stream\r\n\r\n".toByteArray())
                    temp.inputStream().buffered().use { it.copyTo(out) }
                    out.write("\r\n".toByteArray())
                }
                uploadPart("video", "source.mp4", videoUri)
                musicUris.forEachIndexed { index, uri -> uploadPart("music_files", "music-$index.audio", uri) }
                out.write("--$boundary--\r\n".toByteArray())
                out.flush()
            }
            val status = connection.responseCode
            if (status !in 200..299) {
                val body = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val detail = runCatching { JSONObject(body).optString("detail") }.getOrNull()
                throw IllegalStateException(detail?.takeIf { it.isNotBlank() } ?: "El servidor devolvió HTTP $status.")
            }
            require(connection.contentType.orEmpty().contains("video/mp4", ignoreCase = true)) { "El servidor no devolvió un MP4 válido." }
            connection.inputStream.use { input -> result.outputStream().buffered().use { input.copyTo(it) } }
            require(result.length() > 1024L) { "La mezcla de audio está vacía o incompleta." }
            return result
        } catch (e: Exception) {
            result.delete()
            throw e
        } finally {
            temps.forEach { it.delete() }
            connection.disconnect()
        }
    }



    /** Generates an MP3 narration on the configured backend; the provider key never leaves the server. */
    fun generateVoiceover(
        context: Context,
        narration: String,
        backendUrl: String,
        accessToken: String,
        voice: String = "alloy"
    ): File {
        require(backendUrl.startsWith("https://", ignoreCase = true)) { "El servidor debe usar HTTPS." }
        val cleanText = narration.trim()
        require(cleanText.isNotEmpty()) { "Escribe el texto de la narración." }
        require(cleanText.length <= 4000) { "La narración no puede superar 4.000 caracteres." }
        val boundary = "----AIEditor${UUID.randomUUID().toString().replace("-", "")}"
        val result = File.createTempFile("aieditor-voiceover-", ".mp3", context.cacheDir)
        val connection = (URL(backendUrl.trim().trimEnd('/') + "/voiceover").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 30_000
            readTimeout = 240_000
            doOutput = true
            doInput = true
            useCaches = false
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("Accept", "audio/mpeg, application/json")
            setRequestProperty("X-AI-Editor-Token", accessToken.trim())
        }
        try {
            BufferedOutputStream(connection.outputStream).use { out ->
                fun field(name: String, value: String) {
                    out.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray(Charsets.UTF_8))
                }
                field("text", cleanText)
                field("voice", voice)
                field("style", "Narración en español clara, natural y expresiva.")
                out.write("--$boundary--\r\n".toByteArray())
                out.flush()
            }
            val status = connection.responseCode
            if (status !in 200..299) {
                val body = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val detail = runCatching { JSONObject(body).optString("detail") }.getOrNull()
                throw IllegalStateException(detail?.takeIf { it.isNotBlank() } ?: "El servidor devolvió HTTP $status.")
            }
            require(connection.contentType.orEmpty().contains("audio/mpeg", ignoreCase = true)) { "El servidor no devolvió un MP3 válido." }
            connection.inputStream.use { input -> result.outputStream().buffered().use { input.copyTo(it) } }
            require(result.length() > 256L) { "El audio generado está vacío o incompleto." }
            return result
        } catch (e: Exception) {
            result.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }



    /** Generates an MP3 sound effect through the server; the ElevenLabs key never enters the APK. */
    fun generateSoundEffect(
        context: Context,
        prompt: String,
        durationSeconds: Float,
        loop: Boolean,
        backendUrl: String,
        accessToken: String
    ): File {
        require(backendUrl.startsWith("https://", ignoreCase = true)) { "El servidor debe usar HTTPS." }
        val cleanPrompt = prompt.trim()
        require(cleanPrompt.isNotEmpty()) { "Describe el efecto de sonido." }
        require(cleanPrompt.length <= 500) { "La descripción no puede superar 500 caracteres." }
        val boundary = "----AIEditor${UUID.randomUUID().toString().replace("-", "")}"
        val result = File.createTempFile("aieditor-sfx-", ".mp3", context.cacheDir)
        val connection = (URL(backendUrl.trim().trimEnd('/') + "/sound-effect").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 30_000
            readTimeout = 240_000
            doOutput = true
            doInput = true
            useCaches = false
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("Accept", "audio/mpeg, application/json")
            setRequestProperty("X-AI-Editor-Token", accessToken.trim())
        }
        try {
            BufferedOutputStream(connection.outputStream).use { out ->
                fun field(name: String, value: String) {
                    out.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray(Charsets.UTF_8))
                }
                field("prompt", cleanPrompt)
                field("duration_seconds", durationSeconds.coerceIn(0.5f, 30f).toString())
                field("loop", loop.toString())
                out.write("--$boundary--\r\n".toByteArray())
                out.flush()
            }
            val status = connection.responseCode
            if (status !in 200..299) {
                val body = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val detail = runCatching { JSONObject(body).optString("detail") }.getOrNull()
                throw IllegalStateException(detail?.takeIf { it.isNotBlank() } ?: "El servidor devolvió HTTP $status.")
            }
            require(connection.contentType.orEmpty().contains("audio/mpeg", ignoreCase = true)) { "El servidor no devolvió un MP3 válido." }
            connection.inputStream.use { input -> result.outputStream().buffered().use { input.copyTo(it) } }
            require(result.length() > 256L) { "El efecto generado está vacío o incompleto." }
            return result
        } catch (e: Exception) {
            result.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }




    /** Uploads one video, renders an allow-listed FFmpeg visual effect and returns the MP4. */
    fun applyVideoEffect(
        context: Context,
        videoUri: Uri,
        effect: String,
        intensity: Float,
        backendUrl: String,
        accessToken: String
    ): File {
        require(backendUrl.startsWith("https://", ignoreCase = true)) { "El servidor debe usar HTTPS." }
        val allowed = setOf("cinematic", "vintage", "black_white", "vivid", "soft_blur", "sharpen", "warm", "cool")
        require(effect in allowed) { "Efecto no válido." }
        val source = File.createTempFile("aieditor-effect-upload-", ".mp4", context.cacheDir)
        val result = File.createTempFile("aieditor-effect-result-", ".mp4", context.cacheDir)
        val boundary = "----AIEditor${UUID.randomUUID().toString().replace("-", "")}" 
        try {
            context.contentResolver.openInputStream(videoUri).use { input ->
                requireNotNull(input) { "No se pudo abrir el video." }
                source.outputStream().buffered().use { output -> input.copyTo(output) }
            }
            require(source.length() in 1..(500L * 1024L * 1024L)) { "El video está vacío o supera 500 MB." }
            val connection = (URL(backendUrl.trim().trimEnd('/') + "/video-effects").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 30_000
                readTimeout = 1_260_000
                doOutput = true
                doInput = true
                useCaches = false
                setChunkedStreamingMode(1024 * 1024)
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                setRequestProperty("Accept", "video/mp4, application/json")
                setRequestProperty("X-AI-Editor-Token", accessToken.trim())
            }
            try {
                BufferedOutputStream(connection.outputStream).use { out ->
                    fun field(name: String, value: String) {
                        out.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray())
                    }
                    field("effect", effect)
                    field("intensity", intensity.coerceIn(0f, 1f).toString())
                    out.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"video.mp4\"\r\nContent-Type: video/mp4\r\n\r\n".toByteArray())
                    source.inputStream().buffered().use { it.copyTo(out) }
                    out.write("\r\n--$boundary--\r\n".toByteArray())
                }
                val status = connection.responseCode
                if (status !in 200..299) {
                    val body = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val detail = runCatching { JSONObject(body).optString("detail") }.getOrNull()
                    throw IllegalStateException(detail?.takeIf { it.isNotBlank() } ?: "El servidor devolvió HTTP $status.")
                }
                require(connection.contentType.orEmpty().contains("video/mp4", ignoreCase = true)) { "El servidor no devolvió un MP4 válido." }
                connection.inputStream.use { input -> result.outputStream().buffered().use { input.copyTo(it) } }
                require(result.length() > 1024L) { "El video procesado está vacío." }
                return result
            } finally { connection.disconnect() }
        } catch (e: Exception) {
            result.delete()
            throw e
        } finally { source.delete() }
    }

    /** Sends a short video to the backend segmentation model and downloads the composited MP4. */
    fun removeVideoBackground(
        context: Context,
        videoUri: Uri,
        background: String,
        backendUrl: String,
        accessToken: String
    ): File {
        require(backendUrl.startsWith("https://", ignoreCase = true)) { "El servidor debe usar HTTPS." }
        require(background in setOf("blur", "green", "blue", "black", "white")) { "Fondo no válido." }
        val source = File.createTempFile("aieditor-bg-source-", ".mp4", context.cacheDir)
        val result = File.createTempFile("aieditor-bg-result-", ".mp4", context.cacheDir)
        val boundary = "----AIEditor${UUID.randomUUID().toString().replace("-", "")}" 
        try {
            context.contentResolver.openInputStream(videoUri).use { input ->
                requireNotNull(input) { "No se pudo abrir el video." }
                source.outputStream().buffered().use { input.copyTo(it) }
            }
            require(source.length() in 1..(500L * 1024L * 1024L)) { "El video está vacío o supera 500 MB." }
            val connection = (URL(backendUrl.trim().trimEnd('/') + "/background-remove").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 30_000
                readTimeout = 1_800_000
                doOutput = true
                doInput = true
                useCaches = false
                setChunkedStreamingMode(1024 * 1024)
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                setRequestProperty("Accept", "video/mp4, application/json")
                setRequestProperty("X-AI-Editor-Token", accessToken.trim())
            }
            try {
                BufferedOutputStream(connection.outputStream).use { out ->
                    out.write("--$boundary\r\nContent-Disposition: form-data; name=\"background\"\r\n\r\n$background\r\n".toByteArray())
                    out.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"video.mp4\"\r\nContent-Type: video/mp4\r\n\r\n".toByteArray())
                    source.inputStream().buffered().use { it.copyTo(out) }
                    out.write("\r\n--$boundary--\r\n".toByteArray())
                }
                val status = connection.responseCode
                if (status !in 200..299) {
                    val body = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val detail = runCatching { JSONObject(body).optString("detail") }.getOrNull()
                    throw IllegalStateException(detail?.takeIf { it.isNotBlank() } ?: "El servidor devolvió HTTP $status.")
                }
                require(connection.contentType.orEmpty().contains("video/mp4", ignoreCase = true)) { "El servidor no devolvió un MP4 válido." }
                connection.inputStream.use { input -> result.outputStream().buffered().use { input.copyTo(it) } }
                require(result.length() > 1024L) { "El video procesado está vacío." }
                return result
            } finally { connection.disconnect() }
        } catch (e: Exception) {
            result.delete()
            throw e
        } finally { source.delete() }
    }


    /** Generates an original MP3 music bed; the ElevenLabs key never enters the APK. */
    fun generateMusic(
        context: Context,
        prompt: String,
        durationSeconds: Int,
        instrumental: Boolean,
        backendUrl: String,
        accessToken: String
    ): File {
        require(backendUrl.startsWith("https://", ignoreCase = true)) { "El servidor debe usar HTTPS." }
        val cleanPrompt = prompt.trim()
        require(cleanPrompt.isNotEmpty()) { "Describe la música que quieres crear." }
        require(cleanPrompt.length <= 1000) { "La descripción no puede superar 1000 caracteres." }
        val boundary = "----AIEditor${UUID.randomUUID().toString().replace("-", "")}"
        val result = File.createTempFile("aieditor-music-", ".mp3", context.cacheDir)
        val connection = (URL(backendUrl.trim().trimEnd('/') + "/music-generate").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 30_000
            readTimeout = 660_000
            doOutput = true
            doInput = true
            useCaches = false
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("Accept", "audio/mpeg, application/json")
            setRequestProperty("X-AI-Editor-Token", accessToken.trim())
        }
        try {
            BufferedOutputStream(connection.outputStream).use { out ->
                fun field(name: String, value: String) {
                    out.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray(Charsets.UTF_8))
                }
                field("prompt", cleanPrompt)
                field("duration_seconds", durationSeconds.coerceIn(3, 120).toString())
                field("instrumental", instrumental.toString())
                out.write("--$boundary--\r\n".toByteArray())
                out.flush()
            }
            val status = connection.responseCode
            if (status !in 200..299) {
                val body = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val detail = runCatching { JSONObject(body).optString("detail") }.getOrNull()
                throw IllegalStateException(detail?.takeIf { it.isNotBlank() } ?: "El servidor devolvió HTTP $status.")
            }
            require(connection.contentType.orEmpty().contains("audio/mpeg", ignoreCase = true)) { "El servidor no devolvió un MP3 válido." }
            connection.inputStream.use { input -> result.outputStream().buffered().use { input.copyTo(it) } }
            require(result.length() > 1024L) { "La música generada está vacía o incompleta." }
            return result
        } catch (e: Exception) {
            result.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }

    /** Uploads ordered clips and downloads a real FFmpeg xfade render from the configured backend. */
    fun transitionExport(
        context: Context,
        clipUris: List<Uri>,
        backendUrl: String,
        accessToken: String,
        transition: String
    ): File {
        require(backendUrl.startsWith("https://", ignoreCase = true)) {
            "El servidor debe usar HTTPS para proteger tus videos."
        }
        require(clipUris.size in 2..8) { "Selecciona entre 2 y 8 clips." }
        val result = File.createTempFile("aieditor-transitions-", ".mp4", context.cacheDir)
        val boundary = "----AIEditor${UUID.randomUUID().toString().replace("-", "")}"
        val connection = (URL(backendUrl.trim().trimEnd('/') + "/transition-export").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 30_000
            readTimeout = 1_200_000
            doOutput = true
            doInput = true
            useCaches = false
            setChunkedStreamingMode(1024 * 1024)
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("Accept", "video/mp4, application/json")
            setRequestProperty("X-AI-Editor-Token", accessToken.trim())
        }
        try {
            BufferedOutputStream(connection.outputStream).use { out ->
                out.write("--$boundary\r\nContent-Disposition: form-data; name=\"transition\"\r\n\r\n$transition\r\n".toByteArray())
                clipUris.forEachIndexed { index, uri ->
                    val temp = File.createTempFile("aieditor-clip-$index-", ".mp4", context.cacheDir)
                    try {
                        context.contentResolver.openInputStream(uri).use { input ->
                            requireNotNull(input) { "No se pudo abrir el clip ${index + 1}." }
                            temp.outputStream().buffered().use { input.copyTo(it) }
                        }
                        require(temp.length() in 1..(500L * 1024L * 1024L)) { "El clip ${index + 1} está vacío o es demasiado grande." }
                        out.write("--$boundary\r\nContent-Disposition: form-data; name=\"files\"; filename=\"clip-$index.mp4\"\r\nContent-Type: video/mp4\r\n\r\n".toByteArray())
                        temp.inputStream().buffered().use { it.copyTo(out) }
                        out.write("\r\n".toByteArray())
                    } finally { temp.delete() }
                }
                out.write("--$boundary--\r\n".toByteArray())
                out.flush()
            }
            val status = connection.responseCode
            if (status !in 200..299) {
                val body = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val detail = runCatching { JSONObject(body).optString("detail") }.getOrNull()
                throw IllegalStateException(detail?.takeIf { it.isNotBlank() } ?: "El servidor devolvió HTTP $status.")
            }
            require(connection.contentType.orEmpty().contains("video/mp4", ignoreCase = true)) { "El servidor no devolvió un MP4 válido." }
            connection.inputStream.use { input -> result.outputStream().buffered().use { input.copyTo(it) } }
            require(result.length() > 1024L) { "El video generado está vacío o incompleto." }
            return result
        } catch (e: Exception) {
            result.delete()
            throw e
        } finally { connection.disconnect() }
    }


    /** Creates a template-based automatic montage from the selected clips. */
    fun autoMontageExport(
        context: Context,
        clipUris: List<Uri>,
        backendUrl: String,
        accessToken: String,
        template: String
    ): File {
        require(backendUrl.startsWith("https://", ignoreCase = true)) { "El servidor debe usar HTTPS." }
        require(clipUris.size in 2..8) { "Selecciona entre 2 y 8 clips." }
        require(template in setOf("social", "cinematic", "vlog", "clean")) { "Plantilla no válida." }
        val result = File.createTempFile("aieditor-montage-", ".mp4", context.cacheDir)
        val boundary = "----AIEditor${UUID.randomUUID().toString().replace("-", "") }"
        val connection = (URL(backendUrl.trim().trimEnd('/') + "/auto-montage").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = 30_000; readTimeout = 1_800_000
            doOutput = true; doInput = true; useCaches = false
            setChunkedStreamingMode(1024 * 1024)
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("Accept", "video/mp4, application/json")
            setRequestProperty("X-AI-Editor-Token", accessToken.trim())
        }
        try {
            BufferedOutputStream(connection.outputStream).use { out ->
                out.write("--$boundary\r\nContent-Disposition: form-data; name=\"template\"\r\n\r\n$template\r\n".toByteArray())
                clipUris.forEachIndexed { index, uri ->
                    val temp = File.createTempFile("aieditor-montage-clip-$index-", ".mp4", context.cacheDir)
                    try {
                        context.contentResolver.openInputStream(uri).use { input ->
                            requireNotNull(input) { "No se pudo abrir el clip ${index + 1}." }
                            temp.outputStream().buffered().use { input.copyTo(it) }
                        }
                        require(temp.length() in 1..(500L * 1024L * 1024L)) { "El clip ${index + 1} está vacío o supera 500 MB." }
                        out.write("--$boundary\r\nContent-Disposition: form-data; name=\"files\"; filename=\"clip-$index.mp4\"\r\nContent-Type: video/mp4\r\n\r\n".toByteArray())
                        temp.inputStream().buffered().use { it.copyTo(out) }
                        out.write("\r\n".toByteArray())
                    } finally { temp.delete() }
                }
                out.write("--$boundary--\r\n".toByteArray()); out.flush()
            }
            val status = connection.responseCode
            if (status !in 200..299) {
                val body = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val detail = runCatching { JSONObject(body).optString("detail") }.getOrNull()
                throw IllegalStateException(detail?.takeIf { it.isNotBlank() } ?: "El servidor devolvió HTTP $status.")
            }
            require(connection.contentType.orEmpty().contains("video/mp4", ignoreCase = true)) { "El servidor no devolvió un MP4 válido." }
            connection.inputStream.use { input -> result.outputStream().buffered().use { input.copyTo(it) } }
            require(result.length() > 1024L) { "El montaje está vacío o incompleto." }
            return result
        } catch (e: Exception) { result.delete(); throw e }
        finally { connection.disconnect() }
    }


    /** Requests automatic speech recognition and returns an SRT document as UTF-8 text. */
    fun generateSubtitles(
        context: Context,
        videoUri: Uri,
        backendUrl: String,
        accessToken: String
    ): String {
        require(backendUrl.startsWith("https://", ignoreCase = true)) { "El servidor debe usar HTTPS para proteger tu video." }
        require(accessToken.isNotBlank()) { "Introduce el token de acceso del servidor." }
        val source = File.createTempFile("aieditor-subtitles-source-", ".mp4", context.cacheDir)
        val boundary = "----AIEditor${UUID.randomUUID().toString().replace("-", "")}"
        try {
            context.contentResolver.openInputStream(videoUri).use { input ->
                requireNotNull(input) { "No se pudo abrir el video." }
                source.outputStream().buffered().use { input.copyTo(it) }
            }
            require(source.length() in 1..(500L * 1024L * 1024L)) { "El video está vacío o supera 500 MB." }
            val connection = (URL(backendUrl.trim().trimEnd('/') + "/subtitles-generate").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 30_000
                readTimeout = 360_000
                doOutput = true
                doInput = true
                useCaches = false
                setChunkedStreamingMode(1024 * 1024)
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                setRequestProperty("Accept", "application/x-subrip, text/plain, application/json")
                setRequestProperty("X-AI-Editor-Token", accessToken.trim())
            }
            try {
                BufferedOutputStream(connection.outputStream).use { out ->
                    out.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"video.mp4\"\r\nContent-Type: video/mp4\r\n\r\n".toByteArray())
                    source.inputStream().buffered().use { it.copyTo(out) }
                    out.write("\r\n--$boundary--\r\n".toByteArray())
                }
                val status = connection.responseCode
                if (status !in 200..299) {
                    val body = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val detail = runCatching { JSONObject(body).optString("detail") }.getOrNull()
                    throw IllegalStateException(detail?.takeIf { it.isNotBlank() } ?: "El servidor devolvió HTTP $status.")
                }
                val result = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                require(result.contains("-->")) { "El servidor no devolvió un archivo SRT válido." }
                return result
            } finally { connection.disconnect() }
        } finally { source.delete() }
    }


    /** Sends a video to the vision backend for AI color analysis and MP4 rendering. */
    fun correctVideoColor(
        context: Context,
        videoUri: Uri,
        intensity: Float,
        backendUrl: String,
        accessToken: String
    ): File {
        require(backendUrl.startsWith("https://", ignoreCase = true)) { "El servidor debe usar HTTPS." }
        val source = File.createTempFile("aieditor-color-upload-", ".mp4", context.cacheDir)
        val result = File.createTempFile("aieditor-color-result-", ".mp4", context.cacheDir)
        val boundary = "----AIEditor${UUID.randomUUID().toString().replace("-", "")}" 
        try {
            context.contentResolver.openInputStream(videoUri).use { input ->
                requireNotNull(input) { "No se pudo abrir el video." }
                source.outputStream().buffered().use { input.copyTo(it) }
            }
            require(source.length() in 1..(500L * 1024L * 1024L)) { "El video está vacío o supera 500 MB." }
            val connection = (URL(backendUrl.trim().trimEnd('/') + "/color-correction").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 30_000
                readTimeout = 1_260_000
                doOutput = true
                doInput = true
                useCaches = false
                setChunkedStreamingMode(1024 * 1024)
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                setRequestProperty("Accept", "video/mp4, application/json")
                setRequestProperty("X-AI-Editor-Token", accessToken.trim())
            }
            try {
                BufferedOutputStream(connection.outputStream).use { out ->
                    out.write("--$boundary\r\nContent-Disposition: form-data; name=\"intensity\"\r\n\r\n${intensity.coerceIn(0f, 1f)}\r\n".toByteArray())
                    out.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"video.mp4\"\r\nContent-Type: video/mp4\r\n\r\n".toByteArray())
                    source.inputStream().buffered().use { it.copyTo(out) }
                    out.write("\r\n--$boundary--\r\n".toByteArray())
                }
                val status = connection.responseCode
                if (status !in 200..299) {
                    val body = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val detail = runCatching { JSONObject(body).optString("detail") }.getOrNull()
                    throw IllegalStateException(detail?.takeIf { it.isNotBlank() } ?: "El servidor devolvió HTTP $status.")
                }
                require(connection.contentType.orEmpty().contains("video/mp4", ignoreCase = true)) { "El servidor no devolvió un MP4 válido." }
                connection.inputStream.use { input -> result.outputStream().buffered().use { input.copyTo(it) } }
                require(result.length() > 1024L) { "El video corregido está vacío o incompleto." }
                return result
            } finally { connection.disconnect() }
        } catch (e: Exception) {
            result.delete()
            throw e
        } finally { source.delete() }
    }


    /** Tracks the object inside a normalized selection rectangle and downloads the rendered MP4. */
    fun trackObject(
        context: Context,
        videoUri: Uri,
        backendUrl: String,
        accessToken: String,
        x: Float,
        y: Float,
        width: Float,
        height: Float
    ): File {
        require(backendUrl.startsWith("https://", ignoreCase = true)) { "El servidor debe usar HTTPS." }
        require(x in 0f..1f && y in 0f..1f && width > 0f && height > 0f && x + width <= 1f && y + height <= 1f) {
            "Selecciona un objeto dentro del fotograma."
        }
        val source = File.createTempFile("aieditor-track-source-", ".mp4", context.cacheDir)
        val result = File.createTempFile("aieditor-tracked-", ".mp4", context.cacheDir)
        val boundary = "----AIEditor${UUID.randomUUID().toString().replace("-", "") }"
        try {
            context.contentResolver.openInputStream(videoUri).use { input ->
                requireNotNull(input) { "No se pudo abrir el video." }
                source.outputStream().buffered().use { input.copyTo(it) }
            }
            require(source.length() in 1..(500L * 1024L * 1024L)) { "El video está vacío o supera 500 MB." }
            val connection = (URL(backendUrl.trim().trimEnd('/') + "/object-tracking").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 30_000
                readTimeout = 1_800_000
                doOutput = true
                doInput = true
                useCaches = false
                setChunkedStreamingMode(1024 * 1024)
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                setRequestProperty("Accept", "video/mp4, application/json")
                setRequestProperty("X-AI-Editor-Token", accessToken.trim())
            }
            try {
                BufferedOutputStream(connection.outputStream).use { out ->
                    fun field(name: String, value: String) {
                        out.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray())
                    }
                    field("x", x.toString()); field("y", y.toString())
                    field("width", width.toString()); field("height", height.toString())
                    out.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"video.mp4\"\r\nContent-Type: video/mp4\r\n\r\n".toByteArray())
                    source.inputStream().buffered().use { it.copyTo(out) }
                    out.write("\r\n--$boundary--\r\n".toByteArray())
                }
                val status = connection.responseCode
                if (status !in 200..299) {
                    val body = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val detail = runCatching { JSONObject(body).optString("detail") }.getOrNull()
                    throw IllegalStateException(detail?.takeIf { it.isNotBlank() } ?: "El servidor devolvió HTTP $status.")
                }
                require(connection.contentType.orEmpty().contains("video/mp4", ignoreCase = true)) { "El servidor no devolvió un MP4 válido." }
                connection.inputStream.use { input -> result.outputStream().buffered().use { input.copyTo(it) } }
                require(result.length() > 1024L) { "El video con seguimiento está incompleto." }
                return result
            } finally { connection.disconnect() }
        } catch (e: Exception) {
            result.delete()
            throw e
        } finally { source.delete() }
    }

}
