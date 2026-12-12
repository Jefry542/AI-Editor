package com.aieditor.app

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import android.net.Uri
import android.os.Bundle
import android.media.MediaMetadataRetriever
import android.graphics.Bitmap
import android.os.Environment
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.DefaultGainProvider
import androidx.media3.common.audio.GainProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Composition
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.VideoEncoderSettings
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbAdjustment
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.TextOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.StaticOverlaySettings
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Bg = Color(0xFF050A14)
private val Panel = Color(0xFF101B2D)
private val Blue = Color(0xFF168BFF)
private val Cyan = Color(0xFF42D9FF)
private val Muted = Color(0xFF9CB0C9)

data class SubtitleCue(val startMs: Long, val endMs: Long, val text: String)

data class VideoFileInfo(val durationMs: Long, val width: Int, val height: Int, val rotation: Int)

private fun readVideoFileInfo(context: Context, uri: Uri): VideoFileInfo {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(context, uri)
        val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        require(duration > 0L && width > 0 && height > 0) { "No se pudieron leer los datos del video. Prueba con otro archivo MP4 o MOV." }
        return VideoFileInfo(duration, width, height, rotation)
    } finally {
        retriever.release()
    }
}

private fun formatSrtTime(ms: Long): String {
    val safe = ms.coerceAtLeast(0)
    val hours = safe / 3_600_000
    val minutes = (safe % 3_600_000) / 60_000
    val seconds = (safe % 60_000) / 1_000
    val millis = safe % 1_000
    return "%02d:%02d:%02d,%03d".format(hours, minutes, seconds, millis)
}

private fun parseSrt(content: String): List<SubtitleCue> {
    val blocks = content.replace("\r", "").trim().split(Regex("\n\\s*\n"))
    val timeRegex = Regex("(\\d{2}):(\\d{2}):(\\d{2}),(\\d{3})\\s*-->\\s*(\\d{2}):(\\d{2}):(\\d{2}),(\\d{3})")
    return blocks.mapNotNull { block ->
        val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val timeIndex = lines.indexOfFirst { timeRegex.containsMatchIn(it) }
        if (timeIndex < 0) return@mapNotNull null
        val match = timeRegex.find(lines[timeIndex]) ?: return@mapNotNull null
        fun timeAt(offset: Int): Long {
            val h = match.groupValues[offset].toLong()
            val m = match.groupValues[offset + 1].toLong()
            val s = match.groupValues[offset + 2].toLong()
            val ms = match.groupValues[offset + 3].toLong()
            require(m < 60 && s < 60 && ms < 1000) { "Tiempo SRT fuera de rango" }
            return h * 3_600_000 + m * 60_000 + s * 1_000 + ms
        }
        val text = lines.drop(timeIndex + 1).joinToString("\n")
        runCatching {
            val start = timeAt(1)
            val end = timeAt(5)
            if (text.isBlank() || end <= start) null else SubtitleCue(start, end, text)
        }.getOrNull()
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { AIEditorApp() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AIEditorApp() {
    val context = LocalContext.current
    var videoUri by remember { mutableStateOf<Uri?>(null) }
    var audioUri by remember { mutableStateOf<Uri?>(null) }
    var audioTracks by remember { mutableStateOf(listOf<Uri>()) }
    var audioVolume by remember { mutableFloatStateOf(0.8f) }
    var sourceAudioVolume by remember { mutableFloatStateOf(0.35f) }
    var audioFadeIn by remember { mutableFloatStateOf(1f) }
    var audioFadeOut by remember { mutableFloatStateOf(1.5f) }
    var clips by remember { mutableStateOf(listOf<Uri>()) }
    var selectedClip by remember { mutableIntStateOf(0) }
    var prompt by remember { mutableStateOf("") }
    var aiBackendUrl by remember { mutableStateOf(context.getSharedPreferences("ai_editor_project", Context.MODE_PRIVATE).getString("ai_backend_url", "") ?: "") }
    var aiBackendToken by remember { mutableStateOf("") }
    var startSeconds by remember { mutableStateOf("0") }
    var endSeconds by remember { mutableStateOf("") }
    var clipDurationSeconds by remember { mutableFloatStateOf(0f) }
    var assistantMessage by remember {
        mutableStateOf("Importa un video y escribe lo que quieres conseguir. Prepararé un plan de edición.")
    }
    var aiPlan by remember { mutableStateOf("") }
    var pendingPlan by remember { mutableStateOf<AIEditPlan?>(null) }
    var exportStatus by remember { mutableStateOf("Todavía no has exportado ningún video.") }
    var exporting by remember { mutableStateOf(false) }
    var subtitleStart by remember { mutableStateOf("0") }
    var subtitleEnd by remember { mutableStateOf("3") }
    var subtitleText by remember { mutableStateOf("") }
    var subtitleCues by remember { mutableStateOf(listOf<SubtitleCue>()) }
    var subtitleStatus by remember { mutableStateOf("Añade subtítulos manualmente o importa un archivo .srt.") }
    var subtitleBusy by remember { mutableStateOf(false) }
    var audioStatus by remember { mutableStateOf("Todavía no has añadido música.") }
    var voiceoverText by remember { mutableStateOf("") }
    var voiceoverStatus by remember { mutableStateOf("Escribe un texto para crear una narración con IA.") }
    var soundEffectPrompt by remember { mutableStateOf("") }
    var soundEffectDuration by remember { mutableFloatStateOf(5f) }
    var soundEffectLoop by remember { mutableStateOf(false) }
    var soundEffectStatus by remember { mutableStateOf("Describe un sonido para generarlo con IA.") }
    var musicPrompt by remember { mutableStateOf("") }
    var musicDuration by remember { mutableIntStateOf(30) }
    var musicInstrumental by remember { mutableStateOf(true) }
    var musicGenerationStatus by remember { mutableStateOf("Describe el estilo musical que quieres crear.") }
    var videoEffect by remember { mutableStateOf("cinematic") }
    var videoEffectIntensity by remember { mutableFloatStateOf(0.65f) }
    var videoEffectStatus by remember { mutableStateOf("Selecciona un video para aplicar un efecto visual.") }
    var colorCorrectionIntensity by remember { mutableFloatStateOf(0.75f) }
    var colorCorrectionStatus by remember { mutableStateOf("La IA analizará la iluminación, el balance de blancos y la saturación del video.") }
    var backgroundChoice by remember { mutableStateOf("blur") }
    var backgroundStatus by remember { mutableStateOf("Elige un fondo y procesa un video de hasta 60 segundos.") }
    var transitionChoice by remember { mutableStateOf("Ninguna") }
    var montageTemplate by remember { mutableStateOf("Social vertical") }
    var montageTemplateExpanded by remember { mutableStateOf(false) }
    var titleText by remember { mutableStateOf("") }
    var outputQuality by remember { mutableStateOf("1080p") }
    var outputBitrate by remember { mutableStateOf("Automático") }
    var rotationDegrees by remember { mutableFloatStateOf(0f) }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var purpleLook by remember { mutableStateOf(false) }
    var slowMotion by remember { mutableStateOf(false) }
    var analysisBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var projectLoaded by remember { mutableStateOf(false) }

    // Read duration for the interactive trim timeline and keep the selected range valid.
    LaunchedEffect(videoUri) {
        val uri = videoUri
        if (uri == null) {
            clipDurationSeconds = 0f
        } else {
            val info = withContext(Dispatchers.IO) { runCatching { readVideoFileInfo(context, uri) }.getOrNull() }
            val duration = ((info?.durationMs ?: 0L) / 1000f).coerceAtLeast(0f)
            clipDurationSeconds = duration
            if (duration > 0f) {
                val start = startSeconds.toFloatOrNull()?.coerceIn(0f, (duration - 0.1f).coerceAtLeast(0f)) ?: 0f
                val end = endSeconds.toFloatOrNull()?.takeIf { it > start }?.coerceAtMost(duration) ?: duration
                startSeconds = start.toInt().toString()
                endSeconds = end.toInt().toString()
            }
        }
    }

    fun timelineTime(seconds: Float): String {
        val safe = seconds.toInt().coerceAtLeast(0)
        return "%02d:%02d".format(safe / 60, safe % 60)
    }

    // Restore the last editing session before enabling automatic persistence.
    LaunchedEffect(Unit) {
        runCatching {
            val prefs = context.getSharedPreferences("ai_editor_project", Context.MODE_PRIVATE)
            val saved = prefs.getString("project_json", null) ?: return@runCatching
            val json = JSONObject(saved)
            fun readUri(key: String): Uri? = json.optString(key).takeIf { it.isNotBlank() }?.let(Uri::parse)
            videoUri = readUri("video")
            audioUri = readUri("audio")
            val savedAudioTracks = json.optJSONArray("audioTracks") ?: JSONArray()
            audioTracks = buildList { for (i in 0 until savedAudioTracks.length()) { savedAudioTracks.optString(i).takeIf { it.isNotBlank() }?.let { add(Uri.parse(it)) } } }
            if (audioTracks.isEmpty() && audioUri != null) audioTracks = listOf(audioUri!!)
            val savedClips = json.optJSONArray("clips") ?: JSONArray()
            clips = buildList {
                for (i in 0 until savedClips.length()) {
                    savedClips.optString(i).takeIf { it.isNotBlank() }?.let { add(Uri.parse(it)) }
                }
            }
            selectedClip = json.optInt("selectedClip", 0).coerceIn(0, (clips.size - 1).coerceAtLeast(0))
            if (videoUri == null) videoUri = clips.getOrNull(selectedClip)
            startSeconds = json.optString("startSeconds", "0")
            endSeconds = json.optString("endSeconds", "")
            prompt = json.optString("prompt", "")
            audioVolume = json.optDouble("audioVolume", 0.8).toFloat().coerceIn(0f, 1f)
            transitionChoice = json.optString("transitionChoice", "Ninguna")
            titleText = json.optString("titleText", "")
            outputQuality = json.optString("outputQuality", "1080p").takeIf { it in setOf("720p", "1080p", "4K") } ?: "1080p"
            outputBitrate = json.optString("outputBitrate", "Automático").takeIf { it in setOf("Automático", "Eficiente", "Alta calidad", "Máxima calidad") } ?: "Automático"
            rotationDegrees = json.optDouble("rotationDegrees", 0.0).toFloat().coerceIn(-180f, 180f)
            zoomScale = json.optDouble("zoomScale", 1.0).toFloat().coerceIn(1f, 2f)
            purpleLook = json.optBoolean("purpleLook", false)
            slowMotion = json.optBoolean("slowMotion", false)
            subtitleStart = json.optString("subtitleStart", "0")
            subtitleEnd = json.optString("subtitleEnd", "3")
            val savedCues = json.optJSONArray("subtitles") ?: JSONArray()
            subtitleCues = buildList {
                for (i in 0 until savedCues.length()) {
                    val cue = savedCues.optJSONObject(i) ?: continue
                    val start = cue.optLong("start", -1)
                    val end = cue.optLong("end", -1)
                    val text = cue.optString("text", "")
                    if (start >= 0 && end > start && text.isNotBlank()) add(SubtitleCue(start, end, text))
                }
            }
        }
        projectLoaded = true
    }

    // Keep a lightweight local project snapshot so edits survive closing the app.
    LaunchedEffect(projectLoaded, videoUri, audioUri, audioTracks, clips, selectedClip, startSeconds, endSeconds,
        prompt, audioVolume, transitionChoice, titleText, outputQuality, outputBitrate, rotationDegrees, zoomScale, purpleLook, slowMotion, subtitleStart, subtitleEnd, subtitleCues) {
        if (projectLoaded) {
            runCatching {
                val json = JSONObject().apply {
                    put("video", videoUri?.toString() ?: "")
                    put("audio", audioUri?.toString() ?: "")
                    put("audioTracks", JSONArray().apply { audioTracks.forEach { put(it.toString()) } })
                    put("clips", JSONArray().apply { clips.forEach { put(it.toString()) } })
                    put("selectedClip", selectedClip)
                    put("startSeconds", startSeconds)
                    put("endSeconds", endSeconds)
                    put("prompt", prompt)
                    put("audioVolume", audioVolume.toDouble())
                    put("transitionChoice", transitionChoice)
                    put("titleText", titleText)
                    put("outputQuality", outputQuality)
                    put("outputBitrate", outputBitrate)
                    put("rotationDegrees", rotationDegrees.toDouble())
                    put("zoomScale", zoomScale.toDouble())
                    put("purpleLook", purpleLook)
                    put("slowMotion", slowMotion)
                    put("subtitleStart", subtitleStart)
                    put("subtitleEnd", subtitleEnd)
                    put("subtitles", JSONArray().apply {
                        subtitleCues.forEach { cue -> put(JSONObject().apply {
                            put("start", cue.startMs); put("end", cue.endMs); put("text", cue.text)
                        }) }
                    })
                }
                context.getSharedPreferences("ai_editor_project", Context.MODE_PRIVATE)
                    .edit().putString("project_json", json.toString()).apply()
            }
        }
    }

    val srtImporter = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: error("No se pudo leer el archivo")
            }.onSuccess { content ->
                val parsed = parseSrt(content)
                subtitleCues = parsed
                subtitleStatus = if (parsed.isEmpty()) "No se encontraron subtítulos SRT válidos."
                    else "Se importaron ${parsed.size} subtítulos."
            }.onFailure { subtitleStatus = "Error al importar SRT: ${it.localizedMessage}" }
        }
    }
    val srtExporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/x-subrip")
    ) { uri ->
        if (uri != null) {
            runCatching {
                val body = subtitleCues.mapIndexed { index, cue ->
                    "${index + 1}\n${formatSrtTime(cue.startMs)} --> ${formatSrtTime(cue.endMs)}\n${cue.text}"
                }.joinToString("\n\n") + "\n"
                context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(body) }
                    ?: error("No se pudo guardar el archivo")
            }.onSuccess { subtitleStatus = "Archivo SRT guardado correctamente." }
                .onFailure { subtitleStatus = "Error al guardar SRT: ${it.localizedMessage}" }
        }
    }

    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            if (uri !in audioTracks) audioTracks = audioTracks + uri
            audioUri = audioTracks.firstOrNull()
            audioStatus = "${audioTracks.size} pista(s) de audio listas para mezclar."
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            videoUri = uri
            if (uri !in clips) clips = clips + uri
            selectedClip = (clips + uri).indexOf(uri)
            startSeconds = "0"
            endSeconds = ""
            assistantMessage = "Video cargado. Puedes previsualizarlo, indicar un recorte y exportar."
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Blue, secondary = Cyan, background = Bg, surface = Panel,
            onBackground = Color.White, onSurface = Color.White
        )
    ) {
        Scaffold(containerColor = Bg) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(46.dp).background(Blue, RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.Default.Movie, null, tint = Color.White, modifier = Modifier.size(28.dp)) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("AI-Editor", fontSize = 25.sp, color = Color.White)
                        Text("V21 • AUTO EDIT PRO", fontSize = 10.sp, color = Cyan, letterSpacing = 1.2.sp)
                    }
                    Surface(color = Panel, shape = RoundedCornerShape(20.dp)) {
                        Text(" IA ", color = Cyan, modifier = Modifier.padding(10.dp))
                    }
                }

                Text("Sube un video. Escribe qué quieres. Prepara la edición.", color = Color.White, fontSize = 18.sp)
                Text("Importa un clip para comenzar a editar.", color = Muted)
                Text(if (projectLoaded) "Proyecto guardado automáticamente en este dispositivo." else "Restaurando proyecto…", color = Cyan, fontSize = 10.sp)

                Surface(
                    color = Panel, shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth().height(220.dp)
                        .border(1.dp, Blue.copy(alpha = .45f), RoundedCornerShape(20.dp))
                ) {
                    if (videoUri == null) {
                        Column(
                            Modifier.fillMaxSize().padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(Icons.Default.Movie, null, tint = Blue, modifier = Modifier.size(54.dp))
                            Spacer(Modifier.height(10.dp))
                            Text("Todavía no has elegido un video", color = Color.White)
                            Text("Selecciona un video de tu teléfono", color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.height(12.dp))
                            Button(onClick = { picker.launch(arrayOf("video/*")) }) {
                                Icon(Icons.Default.Add, null)
                                Spacer(Modifier.width(6.dp))
                                Text("Importar video")
                            }
                        }
                    } else {
                        key(videoUri) { VideoPreview(uri = videoUri!!) }
                    }
                }

                Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Línea de tiempo", color = Color.White, fontSize = 18.sp, modifier = Modifier.weight(1f))
                            Text("${clips.size} clips", color = Cyan, fontSize = 12.sp)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { picker.launch(arrayOf("video/*")) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Add, null)
                                Spacer(Modifier.width(5.dp))
                                Text("Añadir clip")
                            }
                            OutlinedButton(
                                onClick = {
                                    if (clips.isNotEmpty()) {
                                        clips = clips.toMutableList().also { it.removeAt(selectedClip.coerceIn(0, it.lastIndex)) }
                                        selectedClip = (selectedClip - 1).coerceAtLeast(0)
                                        videoUri = clips.getOrNull(selectedClip)
                                    }
                                },
                                enabled = clips.isNotEmpty(),
                                modifier = Modifier.weight(1f)
                            ) { Text("Quitar clip") }
                        }
                        if (clips.isEmpty()) {
                            Text("Pista de video: añade varios clips para organizarlos.", color = Muted, fontSize = 12.sp)
                        } else {
                            clips.forEachIndexed { index, uri ->
                                Surface(
                                    color = if (index == selectedClip) Color(0xFF12365C) else Color(0xFF0A1220),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                        .border(1.dp, if (index == selectedClip) Blue else Color(0xFF26364C), RoundedCornerShape(10.dp))
                                ) {
                                    Row(
                                        Modifier.padding(9.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Default.Movie, null, tint = Cyan)
                                        Spacer(Modifier.width(8.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text("Clip ${index + 1}", color = Color.White, fontSize = 13.sp)
                                            Text(uri.lastPathSegment ?: "Video seleccionado", color = Muted, fontSize = 10.sp, maxLines = 1)
                                        }
                                        TextButton(onClick = {
                                            selectedClip = index
                                            videoUri = uri
                                            startSeconds = "0"
                                            endSeconds = ""
                                        }) { Text(if (index == selectedClip) "Activo" else "Ver") }
                                        Column {
                                            TextButton(
                                                onClick = {
                                                    if (index > 0) {
                                                        val list = clips.toMutableList()
                                                        val item = list.removeAt(index)
                                                        list.add(index - 1, item)
                                                        clips = list
                                                        selectedClip = index - 1
                                                    }
                                                },
                                                enabled = index > 0,
                                                contentPadding = PaddingValues(2.dp)
                                            ) { Text("↑") }
                                            TextButton(
                                                onClick = {
                                                    if (index < clips.lastIndex) {
                                                        val list = clips.toMutableList()
                                                        val item = list.removeAt(index)
                                                        list.add(index + 1, item)
                                                        clips = list
                                                        selectedClip = index + 1
                                                    }
                                                },
                                                enabled = index < clips.lastIndex,
                                                contentPadding = PaddingValues(2.dp)
                                            ) { Text("↓") }
                                        }
                                    }
                                }
                            }
                        }
                        Divider(color = Color(0xFF26364C))
                        Text("PISTA DE AUDIO", color = Cyan, fontSize = 10.sp, letterSpacing = 1.5.sp)
                        Text("${audioTracks.size} capa(s) de audio superpuestas durante toda la secuencia.", color = Muted, fontSize = 11.sp)
                        Text("PISTA DE SUBTÍTULOS", color = Cyan, fontSize = 10.sp, letterSpacing = 1.5.sp)
                        Text("Puedes crear subtítulos manuales e importar o exportar archivos SRT.", color = Muted, fontSize = 11.sp)
                    }
                }

                if (videoUri != null) {
                    Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Recortar video", color = Color.White, fontSize = 18.sp)
                            Text("Ajusta el fragmento antes de exportar. Los cambios se guardan en tu proyecto.", color = Muted, fontSize = 12.sp)
                            if (clipDurationSeconds > 0f) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("${timelineTime(startSeconds.toFloatOrNull() ?: 0f)}  INICIO", color = Cyan, fontSize = 11.sp)
                                    Text("DURACIÓN ${timelineTime(clipDurationSeconds)}", color = Muted, fontSize = 11.sp)
                                    Text("${timelineTime(endSeconds.toFloatOrNull() ?: clipDurationSeconds)}  FINAL", color = Cyan, fontSize = 11.sp)
                                }
                                Text("VISTA DE FOTOGRAMAS", color = Cyan, fontSize = 10.sp, letterSpacing = 1.4.sp)
                                FrameThumbnailStrip(
                                    context = context,
                                    uri = videoUri!!,
                                    durationMs = (clipDurationSeconds * 1000f).toLong(),
                                    startSeconds = startSeconds.toFloatOrNull() ?: 0f,
                                    endSeconds = endSeconds.toFloatOrNull() ?: clipDurationSeconds,
                                    enabled = !exporting,
                                    onSelectSecond = { second ->
                                        startSeconds = second.toInt().toString()
                                        val currentEnd = endSeconds.toFloatOrNull() ?: clipDurationSeconds
                                        if (currentEnd <= second) endSeconds = (second + 1f).coerceAtMost(clipDurationSeconds).toInt().toString()
                                    }
                                )
                                Text("Toca un fotograma para mover el inicio del recorte.", color = Muted, fontSize = 10.sp)
                                Text("Punto de inicio", color = Color.White, fontSize = 12.sp)
                                Slider(
                                    value = (startSeconds.toFloatOrNull() ?: 0f).coerceIn(0f, (clipDurationSeconds - 1f).coerceAtLeast(0f)),
                                    onValueChange = { value ->
                                        startSeconds = value.toInt().toString()
                                        val currentEnd = endSeconds.toFloatOrNull() ?: clipDurationSeconds
                                        if (currentEnd <= value) endSeconds = (value + 1f).coerceAtMost(clipDurationSeconds).toInt().toString()
                                    },
                                    valueRange = 0f..(clipDurationSeconds - 1f).coerceAtLeast(0f),
                                    enabled = !exporting
                                )
                                Text("Punto final", color = Color.White, fontSize = 12.sp)
                                Slider(
                                    value = (endSeconds.toFloatOrNull() ?: clipDurationSeconds).coerceIn(1f.coerceAtMost(clipDurationSeconds), clipDurationSeconds),
                                    onValueChange = { value ->
                                        endSeconds = value.toInt().coerceAtLeast(((startSeconds.toIntOrNull() ?: 0) + 1)).toString()
                                    },
                                    valueRange = 1f.coerceAtMost(clipDurationSeconds)..clipDurationSeconds,
                                    enabled = !exporting
                                )
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("${timelineTime(startSeconds.toFloatOrNull() ?: 0f)}", color = Muted, fontSize = 10.sp)
                                    Text("Fragmento seleccionado", color = Cyan, fontSize = 10.sp)
                                    Text("${timelineTime(endSeconds.toFloatOrNull() ?: clipDurationSeconds)}", color = Muted, fontSize = 10.sp)
                                }
                            } else {
                                Text("Leyendo duración del video…", color = Muted, fontSize = 11.sp)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    value = startSeconds, onValueChange = { startSeconds = it },
                                    modifier = Modifier.weight(1f), label = { Text("Inicio (s)") },
                                    singleLine = true
                                )
                                OutlinedTextField(
                                    value = endSeconds, onValueChange = { endSeconds = it },
                                    modifier = Modifier.weight(1f), label = { Text("Final (s)") },
                                    placeholder = { Text("Duración total") }, singleLine = true
                                )
                            }
                            Button(
                                enabled = !exporting,
                                onClick = {
                                    val start = startSeconds.toLongOrNull()
                                    val end = endSeconds.toLongOrNull()
                                    when {
                                        start == null || start < 0 -> exportStatus = "El segundo inicial no es válido."
                                        end == null || end <= start -> exportStatus = "Escribe un segundo final mayor que el inicial."
                                        clipDurationSeconds > 0f && end > clipDurationSeconds.toLong() + 1L -> exportStatus = "El segundo final supera la duración del video (${clipDurationSeconds.toInt()} s)."
                                        start > Long.MAX_VALUE / 1000 || end > Long.MAX_VALUE / 1000 -> exportStatus = "El tiempo indicado es demasiado grande."
                                        else -> {
                                            exporting = true
                                            exportStatus = "Preparando exportación…"
                                            exportTrimmedVideo(context, clips.ifEmpty { listOf(videoUri!!) }, selectedClip, start * 1000, end * 1000, audioUri, audioVolume, outputQuality, outputBitrate, titleText, rotationDegrees, zoomScale, purpleLook, slowMotion, audioTracks,
                                                onComplete = { savedLocation ->
                                                    exporting = false
                                                    exportStatus = "Video guardado correctamente en: $savedLocation"
                                                },
                                                onError = { message ->
                                                    exporting = false
                                                    exportStatus = "No se pudo exportar: $message"
                                                }
                                            )
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.FileDownload, null)
                                Spacer(Modifier.width(8.dp))
                                Text(if (exporting) "Exportando…" else "Exportar video MP4")
                            }
                            Text(exportStatus, color = Muted, fontSize = 11.sp)
                        }
                    }
                }

                Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.AutoAwesome, null, tint = Cyan)
                            Spacer(Modifier.width(8.dp))
                            Text("AI Auto-Editor", color = Color.White, fontSize = 18.sp)
                        }
                        Text(assistantMessage, color = Muted, fontSize = 13.sp)
                        Button(
                            onClick = {
                                val source = videoUri
                                if (source == null) {
                                    assistantMessage = "Primero importa un video."
                                } else if (!analysisBusy && !exporting) {
                                    analysisBusy = true
                                    exporting = true
                                    exportStatus = "Analizando fotogramas y preparando tu edición final…"
                                    assistantMessage = "AI-Editor está seleccionando automáticamente el mejor tramo visual."
                                    scope.launch {
                                        val analysis = withContext(Dispatchers.IO) {
                                            runCatching { AutoEditAnalyzer.analyze(context, source) }
                                        }
                                        analysis.onSuccess { result ->
                                            startSeconds = (result.startMs / 1000L).toString()
                                            endSeconds = (result.endMs / 1000L).toString()
                                            titleText = "MOMENTOS DESTACADOS"
                                            outputQuality = "1080p"
                                            zoomScale = 1.04f
                                            rotationDegrees = 0f
                                            purpleLook = false
                                            slowMotion = false
                                            val clipList = listOf(source)
                                            exportTrimmedVideo(
                                                context, clipList, 0, result.startMs, result.endMs,
                                                audioUri, audioVolume, outputQuality, outputBitrate, titleText,
                                                rotationDegrees, zoomScale, purpleLook, slowMotion, audioTracks,
                                                onComplete = { location ->
                                                    exporting = false
                                                    analysisBusy = false
                                                    exportStatus = "Edición terminada y guardada: $location"
                                                    assistantMessage = "Edición automática completada. ${result.explanation}"
                                                    aiPlan = """ANÁLISIS AUTOMÁTICO
• Fotogramas revisados: ${result.sampledFrames}
• Tramo elegido: ${result.startMs / 1000}s – ${result.endMs / 1000}s
• Resolución: 1080p
• Título: MOMENTOS DESTACADOS
• ${result.explanation}"""
                                                },
                                                onError = { message ->
                                                    exporting = false
                                                    analysisBusy = false
                                                    exportStatus = "No se pudo terminar la edición: $message"
                                                    assistantMessage = "El análisis terminó, pero falló la exportación. Puedes ajustar el proyecto y volver a intentarlo."
                                                }
                                            )
                                        }.onFailure { error ->
                                            exporting = false
                                            analysisBusy = false
                                            exportStatus = "No se pudo analizar el video: ${error.localizedMessage ?: "error desconocido"}"
                                            assistantMessage = "Prueba con otro video MP4 o MOV."
                                        }
                                    }
                                }
                            },
                            enabled = !analysisBusy && !exporting,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.AutoAwesome, null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (analysisBusy || exporting) "Creando edición…" else "Editar y exportar automáticamente")
                        }
                        Text("Modo local: análisis heurístico sin conexión. Para comprensión real de escenas, conecta el servidor de IA seguro.", color = Cyan, fontSize = 11.sp)
                        OutlinedTextField(
                            value = aiBackendUrl,
                            onValueChange = {
                                aiBackendUrl = it.trim()
                                context.getSharedPreferences("ai_editor_project", Context.MODE_PRIVATE).edit().putString("ai_backend_url", it.trim()).apply()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("URL HTTPS del servidor AI-Editor") },
                            placeholder = { Text("https://tu-servidor.com") },
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = aiBackendToken, onValueChange = { aiBackendToken = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Token obligatorio del servidor") },
                            placeholder = { Text("Token de acceso") },
                            singleLine = true
                        )
                        Text("Aviso: el modo IA real sube el video a tu servidor y envía fotogramas al proveedor de IA. Usa solo videos que tengas permiso para compartir.", color = Muted, fontSize = 10.sp)
                        OutlinedButton(
                            onClick = {
                                val source = videoUri
                                if (source == null) {
                                    assistantMessage = "Primero importa un video."
                                } else if (aiBackendUrl.isBlank() || aiBackendToken.isBlank()) {
                                    assistantMessage = "Introduce la URL HTTPS y el token de acceso de tu servidor AI-Editor. Consulta ai-backend/README.md para desplegarlo."
                                } else if (!analysisBusy && !exporting) {
                                    analysisBusy = true
                                    exporting = true
                                    exportStatus = "Subiendo el video al servidor seguro para generar el MP4 final…"
                                    assistantMessage = "La IA está analizando, editando y renderizando tu video completo."
                                    scope.launch {
                                        val result = runCatching {
                                            withContext(Dispatchers.IO) {
                                                AICloudEditor.autoEdit(
                                                    context, source, aiBackendUrl, aiBackendToken,
                                                    prompt.ifBlank { "Crea la mejor edición profesional posible para este video." }
                                                )
                                            }
                                        }
                                        result.onSuccess { renderedFile ->
                                            try {
                                                val saved = withContext(Dispatchers.IO) { saveExportToMovies(context, renderedFile) }
                                                renderedFile.delete()
                                                exporting = false
                                                analysisBusy = false
                                                exportStatus = "Edición IA terminada y guardada: $saved"
                                                assistantMessage = "¡Edición automática completada! El servidor analizó el video, generó los subtítulos disponibles y renderizó el MP4 final."
                                            } catch (error: Exception) {
                                                renderedFile.delete()
                                                exporting = false
                                                analysisBusy = false
                                                exportStatus = "El MP4 se generó, pero no se pudo guardar: ${error.localizedMessage ?: "error de almacenamiento"}"
                                                assistantMessage = "La edición terminó, pero ocurrió un problema al guardar el archivo."
                                            }
                                        }.onFailure { error ->
                                            exporting = false
                                            analysisBusy = false
                                            exportStatus = "No se pudo completar la edición IA: ${error.localizedMessage ?: "error desconocido"}"
                                            assistantMessage = "Revisa la URL, el token y que el servidor tenga FFmpeg y la API configurados."
                                        }
                                    }
                                }
                            },
                            enabled = !analysisBusy && !exporting,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.AutoAwesome, null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (analysisBusy || exporting) "IA analizando y editando…" else "IA REAL: editar y exportar")
                        }
                        OutlinedTextField(
                            value = prompt, onValueChange = { prompt = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("Ej.: Haz mi video de Minecraft cinematográfico, con zoom, música épica y efectos morados…") },
                            minLines = 3
                        )
                        Button(
                            onClick = {
                                val source = videoUri
                                if (source == null) {
                                    assistantMessage = "Primero importa un video."
                                    aiPlan = ""
                                    pendingPlan = null
                                } else if (prompt.isBlank()) {
                                    assistantMessage = "Escribe una instrucción para preparar tu edición."
                                    aiPlan = ""
                                    pendingPlan = null
                                } else if (!analysisBusy) {
                                    analysisBusy = true
                                    assistantMessage = "Revisando los datos técnicos del video y preparando el plan…"
                                    scope.launch {
                                        val info = withContext(Dispatchers.IO) { runCatching { readVideoFileInfo(context, source) } }
                                        val plan = AIEditPlanner.createPlan(prompt)
                                        pendingPlan = plan
                                        val technicalReport = info.fold(
                                            { data -> "\n\nDATOS DEL VIDEO\n• Duración: ${data.durationMs / 1000}s\n• Resolución original: ${data.width} × ${data.height}\n• Rotación: ${data.rotation}°\n• Archivo leído correctamente." },
                                            { error -> "\n\nNo se pudieron leer todos los metadatos: ${error.localizedMessage ?: "archivo no compatible"}." }
                                        )
                                        aiPlan = plan.summary + technicalReport
                                        plan.startSeconds?.let { startSeconds = it.toString() }
                                        plan.endSeconds?.let { endSeconds = it.toString() }
                                        if (plan.startSeconds == null && plan.endSeconds == null && endSeconds.isBlank()) {
                                            info.getOrNull()?.let { endSeconds = (it.durationMs / 1000L).coerceAtLeast(1L).toString() }
                                        }
                                        assistantMessage = "Plan preparado. Se analizaron los metadatos locales; no se ha enviado el video a un servicio de IA ni se ha realizado reconocimiento visual de escenas."
                                        analysisBusy = false
                                    }
                                }
                            },
                            enabled = !analysisBusy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.AutoAwesome, null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (analysisBusy) "Analizando…" else "Analizar video y preparar edición")
                        }
                        if (aiPlan.isNotBlank()) {
                            Surface(
                                color = Color(0xFF0A223B),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth().border(1.dp, Blue.copy(alpha = .5f), RoundedCornerShape(12.dp))
                            ) {
                                Text(aiPlan, color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(12.dp))
                            }
                            Button(
                                onClick = {
                                    val plan = pendingPlan
                                    if (plan != null) {
                                        plan.startSeconds?.let { startSeconds = it.toString() }
                                        plan.endSeconds?.let { endSeconds = it.toString() }
                                        plan.suggestedTitle?.let { titleText = it }
                                        plan.zoom?.let { zoomScale = it.coerceIn(1f, 2f) }
                                        purpleLook = plan.purpleLookRequested
                                        slowMotion = plan.slowMotionRequested
                                        plan.rotation?.let { rotationDegrees = it.coerceIn(-180f, 180f) }
                                        plan.quality?.let { outputQuality = it }
                                        plan.transition?.let { transitionChoice = it }
                                        assistantMessage = if (plan.musicRequested && audioUri == null) {
                                            "Ajustes compatibles aplicados. Ahora selecciona una pista en Música y audio; la app no descarga música por su cuenta."
                                        } else {
                                            "Ajustes compatibles aplicados. Revisa el video y exporta cuando estés conforme."
                                        }
                                    }
                                },
                                enabled = pendingPlan != null,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.AutoAwesome, null)
                                Spacer(Modifier.width(8.dp))
                                Text("Aplicar ajustes compatibles")
                            }
                        }
                    }
                }

                Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Textos y efectos", color = Color.White, fontSize = 18.sp)
                        OutlinedTextField(
                            value = titleText, onValueChange = { titleText = it.take(80) },
                            modifier = Modifier.fillMaxWidth(), label = { Text("Título sobre el video") },
                            placeholder = { Text("Escribe un título (opcional)") }, singleLine = true
                        )
                        var qualityExpanded by remember { mutableStateOf(false) }
                        ExposedDropdownMenuBox(expanded = qualityExpanded, onExpandedChange = { qualityExpanded = !qualityExpanded }) {
                            OutlinedTextField(
                                value = outputQuality, onValueChange = {}, readOnly = true,
                                label = { Text("Resolución de exportación") },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = qualityExpanded) },
                                modifier = Modifier.menuAnchor().fillMaxWidth()
                            )
                            ExposedDropdownMenu(expanded = qualityExpanded, onDismissRequest = { qualityExpanded = false }) {
                                listOf("720p", "1080p", "4K").forEach { item ->
                                    DropdownMenuItem(text = { Text(item) }, onClick = { outputQuality = item; qualityExpanded = false })
                                }
                            }
                        }
                        var bitrateExpanded by remember { mutableStateOf(false) }
                        ExposedDropdownMenuBox(expanded = bitrateExpanded, onExpandedChange = { bitrateExpanded = !bitrateExpanded }) {
                            OutlinedTextField(
                                value = outputBitrate, onValueChange = {}, readOnly = true,
                                label = { Text("Calidad / bitrate") },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = bitrateExpanded) },
                                modifier = Modifier.menuAnchor().fillMaxWidth()
                            )
                            ExposedDropdownMenu(expanded = bitrateExpanded, onDismissRequest = { bitrateExpanded = false }) {
                                listOf("Automático", "Eficiente", "Alta calidad", "Máxima calidad").forEach { item ->
                                    DropdownMenuItem(text = { Text(item) }, onClick = { outputBitrate = item; bitrateExpanded = false })
                                }
                            }
                        }
                        Text("FPS: se conserva la frecuencia de fotogramas de origen cuando el dispositivo y el formato lo permiten.", color = Muted, fontSize = 10.sp)
                        Text("Rotación: ${rotationDegrees.toInt()}°", color = Muted, fontSize = 12.sp)
                        Slider(value = rotationDegrees, onValueChange = { rotationDegrees = it }, valueRange = -180f..180f)
                        Text("Zoom: ${"%.1f".format(zoomScale)}x", color = Muted, fontSize = 12.sp)
                        Slider(value = zoomScale, onValueChange = { zoomScale = it }, valueRange = 1f..2f)
                        Text("El título, la rotación, el zoom y la resolución seleccionada se aplican al exportar.", color = Cyan, fontSize = 11.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Gradación morada", color = Color.White, fontSize = 13.sp)
                                Text("Tono violeta aplicado al renderizado", color = Muted, fontSize = 10.sp)
                            }
                            Switch(checked = purpleLook, onCheckedChange = { purpleLook = it })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Cámara lenta 0.5x", color = Color.White, fontSize = 13.sp)
                                Text("Reduce la velocidad del clip exportado", color = Muted, fontSize = 10.sp)
                            }
                            Switch(checked = slowMotion, onCheckedChange = { slowMotion = it })
                        }
                    }
                }

                Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.MusicNote, null, tint = Cyan)
                            Spacer(Modifier.width(8.dp))
                            Text("Música y audio", color = Color.White, fontSize = 18.sp)
                        }
                        Text(
                            audioUri?.lastPathSegment ?: "Añade una pista de audio desde tu teléfono.",
                            color = Muted, fontSize = 12.sp, maxLines = 2
                        )
                        Button(onClick = { audioPicker.launch(arrayOf("audio/*")) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.Add, null)
                            Spacer(Modifier.width(8.dp))
                            Text("Añadir música")
                        }
                        audioTracks.forEachIndexed { index, track ->
                            Row(
                                Modifier.fillMaxWidth().background(Color(0xFF0A1220), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.MusicNote, null, tint = Cyan)
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("Audio ${index + 1}", color = Color.White, fontSize = 12.sp)
                                    Text(track.lastPathSegment ?: "Pista de audio", color = Muted, fontSize = 10.sp, maxLines = 1)
                                }
                                TextButton(onClick = {
                                    audioTracks = audioTracks.filterIndexed { trackIndex, _ -> trackIndex != index }
                                    audioUri = audioTracks.firstOrNull()
                                    audioStatus = "${audioTracks.size} pista(s) de audio en el proyecto."
                                }) { Text("Quitar") }
                            }
                        }
                        Divider(color = Color(0xFF26364C))
                        Text("Voz IA / Narración", color = Cyan, fontSize = 15.sp)
                        OutlinedTextField(
                            value = voiceoverText,
                            onValueChange = { voiceoverText = it.take(4000) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Texto que dirá la voz IA") },
                            placeholder = { Text("Ej.: Bienvenidos a este video...") },
                            minLines = 3,
                            maxLines = 6
                        )
                        Text("${voiceoverText.length}/4000 caracteres", color = Muted, fontSize = 10.sp)
                        Button(
                            onClick = {
                                when {
                                    voiceoverText.isBlank() -> voiceoverStatus = "Escribe primero el texto de la narración."
                                    aiBackendUrl.isBlank() || aiBackendToken.isBlank() -> voiceoverStatus = "Configura la URL HTTPS y el token del servidor."
                                    else -> {
                                        exporting = true
                                        voiceoverStatus = "Generando narración con voz IA…"
                                        scope.launch {
                                            var generated: File? = null
                                            try {
                                                generated = withContext(Dispatchers.IO) { AICloudEditor.generateVoiceover(context, voiceoverText, aiBackendUrl, aiBackendToken) }
                                                val voiceFile = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir, "AI-Editor-Voiceover-${System.currentTimeMillis()}.mp3")
                                                withContext(Dispatchers.IO) { generated!!.copyTo(voiceFile, overwrite = true) }
                                                val voiceUri = Uri.fromFile(voiceFile)
                                                if (voiceUri !in audioTracks) audioTracks = audioTracks + voiceUri
                                                audioUri = audioTracks.firstOrNull()
                                                voiceoverStatus = "Narración creada y añadida como pista ${audioTracks.size}. Ya puedes mezclarla con tu video."
                                            } catch (error: Exception) {
                                                voiceoverStatus = "No se pudo generar la voz: ${error.localizedMessage ?: "error desconocido"}"
                                            } finally {
                                                generated?.delete()
                                                exporting = false
                                            }
                                        }
                                    }
                                }
                            },
                            enabled = !exporting && voiceoverText.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.AutoAwesome, null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (exporting) "Generando voz…" else "Generar narración IA y añadir pista")
                        }
                        Text(voiceoverStatus, color = Muted, fontSize = 11.sp)
                        Text("La narración se guarda en el almacenamiento privado de la app y aparece como una pista de audio.", color = Muted, fontSize = 10.sp)
                        Divider(color = Color(0xFF26364C))
                        Text("Efectos de sonido IA", color = Cyan, fontSize = 15.sp)
                        OutlinedTextField(
                            value = soundEffectPrompt,
                            onValueChange = { soundEffectPrompt = it.take(500) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Describe el sonido") },
                            placeholder = { Text("Ej.: lluvia suave sobre una ventana y truenos lejanos") },
                            minLines = 2, maxLines = 4
                        )
                        Text("${soundEffectPrompt.length}/500 caracteres", color = Muted, fontSize = 10.sp)
                        Text("Duración: ${"%.1f".format(soundEffectDuration)} s", color = Color.White, fontSize = 12.sp)
                        Slider(value = soundEffectDuration, onValueChange = { soundEffectDuration = it }, valueRange = 0.5f..30f)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = soundEffectLoop, onCheckedChange = { soundEffectLoop = it })
                            Text("Crear sonido en bucle", color = Color.White, fontSize = 12.sp)
                        }
                        Button(
                            onClick = {
                                when {
                                    soundEffectPrompt.isBlank() -> soundEffectStatus = "Describe primero el efecto que quieres crear."
                                    audioTracks.size >= 8 -> soundEffectStatus = "Ya tienes 8 pistas. Quita una antes de añadir otro efecto."
                                    aiBackendUrl.isBlank() || aiBackendToken.isBlank() -> soundEffectStatus = "Configura la URL HTTPS y el token del servidor."
                                    else -> {
                                        exporting = true
                                        soundEffectStatus = "Generando efecto de sonido IA…"
                                        scope.launch {
                                            var generated: File? = null
                                            try {
                                                generated = withContext(Dispatchers.IO) { AICloudEditor.generateSoundEffect(context, soundEffectPrompt, soundEffectDuration, soundEffectLoop, aiBackendUrl, aiBackendToken) }
                                                val soundFile = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir, "AI-Editor-SFX-${System.currentTimeMillis()}.mp3")
                                                withContext(Dispatchers.IO) { generated!!.copyTo(soundFile, overwrite = true) }
                                                val soundUri = Uri.fromFile(soundFile)
                                                if (soundUri !in audioTracks) audioTracks = audioTracks + soundUri
                                                audioUri = audioTracks.firstOrNull()
                                                soundEffectStatus = "Efecto generado y añadido como pista ${audioTracks.size}. Ya puedes mezclarlo con el video."
                                            } catch (error: Exception) {
                                                soundEffectStatus = "No se pudo generar el efecto: ${error.localizedMessage ?: "error desconocido"}"
                                            } finally {
                                                generated?.delete()
                                                exporting = false
                                            }
                                        }
                                    }
                                }
                            },
                            enabled = !exporting && soundEffectPrompt.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.AutoAwesome, null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (exporting) "Generando sonido…" else "Generar efecto y añadir pista")
                        }
                        Text(soundEffectStatus, color = Muted, fontSize = 11.sp)
                        Text("Los efectos se generan en el servidor y se añaden como MP3 a tus pistas de audio.", color = Muted, fontSize = 10.sp)
                        Divider(color = Color(0xFF26364C))
                        Text("AI Music Studio", color = Cyan, fontSize = 15.sp)
                        OutlinedTextField(
                            value = musicPrompt,
                            onValueChange = { musicPrompt = it.take(1000) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Describe el estilo musical") },
                            placeholder = { Text("Ej.: música electrónica cinematográfica, energética y original") },
                            minLines = 2, maxLines = 4
                        )
                        Text("Duración: ${musicDuration} s", color = Color.White, fontSize = 12.sp)
                        Slider(value = musicDuration.toFloat(), onValueChange = { musicDuration = it.toInt() }, valueRange = 3f..120f, steps = 38)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = musicInstrumental, onCheckedChange = { musicInstrumental = it })
                            Text("Solo instrumental", color = Color.White, fontSize = 12.sp)
                        }
                        Button(
                            onClick = {
                                when {
                                    musicPrompt.isBlank() -> musicGenerationStatus = "Describe primero la música que quieres crear."
                                    audioTracks.size >= 8 -> musicGenerationStatus = "Ya tienes 8 pistas. Quita una antes de añadir música."
                                    aiBackendUrl.isBlank() || aiBackendToken.isBlank() -> musicGenerationStatus = "Configura la URL HTTPS y el token del servidor."
                                    else -> {
                                        exporting = true
                                        musicGenerationStatus = "Generando música original…"
                                        scope.launch {
                                            var generated: File? = null
                                            try {
                                                generated = withContext(Dispatchers.IO) { AICloudEditor.generateMusic(context, musicPrompt, musicDuration, musicInstrumental, aiBackendUrl, aiBackendToken) }
                                                val musicFile = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir, "AI-Editor-Music-${System.currentTimeMillis()}.mp3")
                                                withContext(Dispatchers.IO) { generated!!.copyTo(musicFile, overwrite = true) }
                                                val musicUri = Uri.fromFile(musicFile)
                                                if (musicUri !in audioTracks) audioTracks = audioTracks + musicUri
                                                audioUri = audioTracks.firstOrNull()
                                                musicGenerationStatus = "Música creada y añadida como pista ${audioTracks.size}. Ya puedes mezclarla con el video."
                                            } catch (error: Exception) {
                                                musicGenerationStatus = "No se pudo generar la música: ${error.localizedMessage ?: "error desconocido"}"
                                            } finally {
                                                generated?.delete()
                                                exporting = false
                                            }
                                        }
                                    }
                                }
                            },
                            enabled = !exporting && musicPrompt.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.AutoAwesome, null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (exporting) "Generando música…" else "Generar música IA y añadir pista")
                        }
                        Text(musicGenerationStatus, color = Muted, fontSize = 11.sp)
                        Text("La generación usa la API del servidor y puede consumir créditos del proveedor. Pide a un adulto que supervise la configuración y cualquier facturación.", color = Muted, fontSize = 10.sp)
                        Divider(color = Color(0xFF26364C))
                        Text("AI Color Correction · V36", color = Cyan, fontSize = 16.sp)
                        Text("La IA analiza fotogramas del video y ajusta exposición, contraste, saturación, gamma y temperatura para conseguir un color más natural.", color = Muted, fontSize = 10.sp)
                        Text("Intensidad de la corrección: ${(colorCorrectionIntensity * 100).toInt()}%", color = Color.White, fontSize = 12.sp)
                        Slider(value = colorCorrectionIntensity, onValueChange = { colorCorrectionIntensity = it }, valueRange = 0f..1f)
                        Button(onClick = {
                            val source = videoUri
                            when {
                                source == null -> colorCorrectionStatus = "Primero importa un video."
                                aiBackendUrl.isBlank() || aiBackendToken.isBlank() -> colorCorrectionStatus = "Configura la URL HTTPS y el token del servidor."
                                else -> {
                                    exporting = true
                                    colorCorrectionStatus = "La IA está analizando los fotogramas y corrigiendo el color…"
                                    scope.launch {
                                        var rendered: File? = null
                                        try {
                                            rendered = withContext(Dispatchers.IO) { AICloudEditor.correctVideoColor(context, source, colorCorrectionIntensity, aiBackendUrl, aiBackendToken) }
                                            val destination = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir, "AI-Editor-V36-Color-${System.currentTimeMillis()}.mp4")
                                            withContext(Dispatchers.IO) { rendered!!.copyTo(destination, overwrite = true) }
                                            videoUri = Uri.fromFile(destination)
                                            colorCorrectionStatus = "Corrección de color completada. El MP4 corregido está listo para previsualizar y exportar."
                                        } catch (error: Exception) {
                                            colorCorrectionStatus = "No se pudo corregir el color: ${error.localizedMessage ?: "error desconocido"}"
                                        } finally {
                                            rendered?.delete()
                                            exporting = false
                                        }
                                    }
                                }
                            }
                        }, enabled = !exporting, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.AutoAwesome, null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (exporting) "Analizando y corrigiendo…" else "Corregir color con IA")
                        }
                        Text(colorCorrectionStatus, color = Muted, fontSize = 11.sp)
                        Text("Requiere backend V2.1.0, HTTPS, AI_EDITOR_TOKEN y OPENAI_API_KEY. El original no se sobrescribe.", color = Muted, fontSize = 10.sp)
                        Divider(color = Color(0xFF26364C))
                        Text("AI Video Effects", color = Cyan, fontSize = 15.sp)
                        Text("Aplica un acabado visual real y exporta un nuevo MP4 sin modificar el original.", color = Muted, fontSize = 10.sp)
                        val effectOptions = listOf("Cinemático" to "cinematic", "Vintage" to "vintage", "Blanco y negro" to "black_white", "Colores vivos" to "vivid", "Desenfoque suave" to "soft_blur", "Enfoque" to "sharpen", "Cálido" to "warm", "Frío" to "cool")
                        effectOptions.forEach { (label, value) ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                RadioButton(selected = videoEffect == value, onClick = { videoEffect = value })
                                Text(label, color = Color.White, fontSize = 12.sp)
                            }
                        }
                        Text("Intensidad: ${(videoEffectIntensity * 100).toInt()}%", color = Color.White, fontSize = 12.sp)
                        Slider(value = videoEffectIntensity, onValueChange = { videoEffectIntensity = it }, valueRange = 0f..1f)
                        Button(onClick = {
                            val source = videoUri
                            when {
                                source == null -> videoEffectStatus = "Primero importa un video."
                                aiBackendUrl.isBlank() || aiBackendToken.isBlank() -> videoEffectStatus = "Configura la URL HTTPS y el token del servidor."
                                else -> {
                                    exporting = true
                                    videoEffectStatus = "Aplicando efecto y renderizando MP4…"
                                    scope.launch {
                                        var rendered: File? = null
                                        try {
                                            rendered = withContext(Dispatchers.IO) { AICloudEditor.applyVideoEffect(context, source, videoEffect, videoEffectIntensity, aiBackendUrl, aiBackendToken) }
                                            val destination = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir, "AI-Editor-Effect-${System.currentTimeMillis()}.mp4")
                                            withContext(Dispatchers.IO) { rendered!!.copyTo(destination, overwrite = true) }
                                            videoUri = Uri.fromFile(destination)
                                            videoEffectStatus = "Efecto aplicado. El nuevo video está listo para previsualizar y exportar."
                                        } catch (error: Exception) {
                                            videoEffectStatus = "No se pudo aplicar el efecto: ${error.localizedMessage ?: "error desconocido"}"
                                        } finally {
                                            rendered?.delete()
                                            exporting = false
                                        }
                                    }
                                }
                            }
                        }, enabled = !exporting, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.AutoAwesome, null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (exporting) "Procesando video…" else "Aplicar efecto y renderizar MP4")
                        }
                        Text(videoEffectStatus, color = Muted, fontSize = 11.sp)
                        Text("El procesamiento usa FFmpeg en tu servidor. La intensidad se limita automáticamente.", color = Muted, fontSize = 10.sp)
                        Divider(color = Color(0xFF26364C))
                        Text("AI Background Remover", color = Cyan, fontSize = 15.sp)
                        Text("La IA separa al sujeto del fondo y genera un MP4 nuevo. Máximo 60 segundos por video.", color = Muted, fontSize = 10.sp)
                        val backgroundOptions = listOf("Desenfocado" to "blur", "Verde" to "green", "Azul" to "blue", "Negro" to "black", "Blanco" to "white")
                        backgroundOptions.forEach { (label, value) ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                RadioButton(selected = backgroundChoice == value, onClick = { backgroundChoice = value })
                                Text(label, color = Color.White, fontSize = 12.sp)
                            }
                        }
                        Button(onClick = {
                            val source = videoUri
                            when {
                                source == null -> backgroundStatus = "Primero importa un video."
                                aiBackendUrl.isBlank() || aiBackendToken.isBlank() -> backgroundStatus = "Configura la URL HTTPS y el token del servidor."
                                else -> {
                                    exporting = true
                                    backgroundStatus = "La IA está separando el sujeto y renderizando el video…"
                                    scope.launch {
                                        var rendered: File? = null
                                        try {
                                            rendered = withContext(Dispatchers.IO) { AICloudEditor.removeVideoBackground(context, source, backgroundChoice, aiBackendUrl, aiBackendToken) }
                                            val destination = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir, "AI-Editor-NoBackground-${System.currentTimeMillis()}.mp4")
                                            withContext(Dispatchers.IO) { rendered!!.copyTo(destination, overwrite = true) }
                                            videoUri = Uri.fromFile(destination)
                                            backgroundStatus = "Fondo procesado. El nuevo video está listo para previsualizar y exportar."
                                        } catch (error: Exception) {
                                            backgroundStatus = "No se pudo quitar el fondo: ${error.localizedMessage ?: "error desconocido"}"
                                        } finally {
                                            rendered?.delete()
                                            exporting = false
                                        }
                                    }
                                }
                            }
                        }, enabled = !exporting, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.AutoAwesome, null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (exporting) "Eliminando fondo…" else "Eliminar fondo con IA")
                        }
                        Text(backgroundStatus, color = Muted, fontSize = 11.sp)
                        Text("Requiere rembg[cpu] en el backend. El primer uso descarga el modelo U2-Net; el servidor necesita memoria y CPU suficientes.", color = Muted, fontSize = 10.sp)
                        Divider(color = Color(0xFF26364C))
                        Text("Volumen de música: ${(audioVolume * 100).toInt()}%", color = Color.White, fontSize = 12.sp)
                        Slider(value = audioVolume, onValueChange = { audioVolume = it }, valueRange = 0f..1f)
                        Text("Audio original: ${(sourceAudioVolume * 100).toInt()}%", color = Color.White, fontSize = 12.sp)
                        Slider(value = sourceAudioVolume, onValueChange = { sourceAudioVolume = it }, valueRange = 0f..1f)
                        Text("Fundido de entrada: ${"%.1f".format(audioFadeIn)} s", color = Color.White, fontSize = 12.sp)
                        Slider(value = audioFadeIn, onValueChange = { audioFadeIn = it }, valueRange = 0f..10f)
                        Text("Fundido de salida: ${"%.1f".format(audioFadeOut)} s", color = Color.White, fontSize = 12.sp)
                        Slider(value = audioFadeOut, onValueChange = { audioFadeOut = it }, valueRange = 0f..10f)
                        Button(
                            onClick = {
                                val selectedMusic = (listOfNotNull(audioUri) + audioTracks).distinct()
                                val sourceVideo = videoUri
                                when {
                                    sourceVideo == null -> audioStatus = "Primero selecciona un video."
                                    selectedMusic.isEmpty() -> audioStatus = "Añade al menos una pista de música."
                                    aiBackendUrl.isBlank() || aiBackendToken.isBlank() -> audioStatus = "Configura la URL HTTPS y el token del servidor."
                                    else -> {
                                        exporting = true
                                        audioStatus = "Mezclando música y audio original en el servidor…"
                                        scope.launch {
                                            try {
                                                val rendered = withContext(Dispatchers.IO) {
                                                    AICloudEditor.audioMixExport(context, sourceVideo, selectedMusic, aiBackendUrl, aiBackendToken, audioVolume, sourceAudioVolume, audioFadeIn, audioFadeOut)
                                                }
                                                val saved = withContext(Dispatchers.IO) { saveExportToMovies(context, rendered) }
                                                rendered.delete()
                                                audioStatus = "Mezcla terminada y guardada en: $saved"
                                            } catch (error: Exception) {
                                                audioStatus = "No se pudo mezclar el audio: ${error.localizedMessage ?: "error desconocido"}"
                                            } finally { exporting = false }
                                        }
                                    }
                                }
                            },
                            enabled = !exporting && audioTracks.isNotEmpty() || (!exporting && audioUri != null),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.FileDownload, null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (exporting) "Procesando audio…" else "Mezclar y exportar MP4")
                        }
                        if (audioUri != null) {
                            OutlinedButton(
                                onClick = { audioStatus = "Pista lista para exportar: ${audioUri?.lastPathSegment}" },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Revisar pista seleccionada") }
                        }
                        Text(audioStatus, color = Muted, fontSize = 11.sp)
                        Divider(color = Color(0xFF26364C))
                        Text("Transiciones entre clips", color = Cyan, fontSize = 14.sp)
                        var transitionExpanded by remember { mutableStateOf(false) }
                        ExposedDropdownMenuBox(
                            expanded = transitionExpanded,
                            onExpandedChange = { transitionExpanded = !transitionExpanded }
                        ) {
                            OutlinedTextField(
                                value = transitionChoice,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Estilo de transición") },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = transitionExpanded) },
                                modifier = Modifier.menuAnchor().fillMaxWidth()
                            )
                            ExposedDropdownMenu(
                                expanded = transitionExpanded,
                                onDismissRequest = { transitionExpanded = false }
                            ) {
                                listOf("Ninguna", "Fundido", "Deslizar", "Zoom", "Suave").forEach { choice ->
                                    DropdownMenuItem(
                                        text = { Text(choice) },
                                        onClick = { transitionChoice = choice; transitionExpanded = false }
                                    )
                                }
                            }
                        }
                        Button(
                            onClick = {
                                if (clips.size !in 2..8) {
                                    exportStatus = "Añade entre 2 y 8 clips para renderizar transiciones."
                                } else if (transitionChoice == "Ninguna") {
                                    exportStatus = "Elige Fundido, Deslizar, Zoom o Suave antes de renderizar."
                                } else if (aiBackendUrl.isBlank() || aiBackendToken.isBlank()) {
                                    exportStatus = "Configura la URL HTTPS y el token del servidor AI-Editor."
                                } else {
                                    exporting = true
                                    exportStatus = "Subiendo clips y renderizando transiciones reales…"
                                    scope.launch {
                                        try {
                                            val style = when (transitionChoice) {
                                                "Deslizar" -> "slide"
                                                "Zoom" -> "zoom"
                                                "Fundido" -> "fade"
                                                "Suave" -> "smooth"
                                                else -> "fade"
                                            }
                                            val rendered = withContext(Dispatchers.IO) {
                                                AICloudEditor.transitionExport(context, clips, aiBackendUrl, aiBackendToken, style)
                                            }
                                            val saved = withContext(Dispatchers.IO) { saveExportToMovies(context, rendered) }
                                            rendered.delete()
                                            exportStatus = "Transiciones renderizadas y guardadas en: $saved"
                                        } catch (error: Exception) {
                                            exportStatus = "No se pudieron renderizar las transiciones: ${error.localizedMessage ?: "error desconocido"}"
                                        } finally { exporting = false }
                                    }
                                }
                            },
                            enabled = !exporting && clips.size in 2..8 && transitionChoice != "Ninguna",
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Movie, null)
                            Spacer(Modifier.width(8.dp))
                            Text("Renderizar clips con transición")
                        }
                        Text(
                            "Esta exportación usa el servidor HTTPS y FFmpeg para crear transiciones reales. Admite 2–8 clips; si todos tienen audio, también aplica fundidos de audio. Si algún clip no tiene audio, el resultado será silencioso. Este render no mezcla las pistas de música del editor.",
                            color = Muted, fontSize = 10.sp
                        )
                        Divider(color = Color(0xFF26364C))
                        Text("Plantillas y montajes automáticos · V38", color = Cyan, fontSize = 14.sp)
                        var montageOptionsExpanded by remember { mutableStateOf(false) }
                        ExposedDropdownMenuBox(
                            expanded = montageOptionsExpanded,
                            onExpandedChange = { montageOptionsExpanded = !montageOptionsExpanded }
                        ) {
                            OutlinedTextField(
                                value = montageTemplate,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Plantilla de montaje") },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = montageOptionsExpanded) },
                                modifier = Modifier.menuAnchor().fillMaxWidth()
                            )
                            ExposedDropdownMenu(expanded = montageOptionsExpanded, onDismissRequest = { montageOptionsExpanded = false }) {
                                listOf("Social vertical", "Cinemático", "Vlog", "Limpio").forEach { choice ->
                                    DropdownMenuItem(text = { Text(choice) }, onClick = { montageTemplate = choice; montageOptionsExpanded = false })
                                }
                            }
                        }
                        Button(
                            onClick = {
                                when {
                                    clips.size !in 2..8 -> exportStatus = "Añade entre 2 y 8 clips para crear un montaje automático."
                                    aiBackendUrl.isBlank() || aiBackendToken.isBlank() -> exportStatus = "Configura la URL HTTPS y el token del servidor AI-Editor."
                                    else -> {
                                        exporting = true
                                        exportStatus = "Creando montaje automático con la plantilla seleccionada…"
                                        scope.launch {
                                            try {
                                                val template = when (montageTemplate) {
                                                    "Cinemático" -> "cinematic"
                                                    "Vlog" -> "vlog"
                                                    "Limpio" -> "clean"
                                                    else -> "social"
                                                }
                                                val rendered = withContext(Dispatchers.IO) {
                                                    AICloudEditor.autoMontageExport(context, clips, aiBackendUrl, aiBackendToken, template)
                                                }
                                                val saved = withContext(Dispatchers.IO) { saveExportToMovies(context, rendered) }
                                                rendered.delete()
                                                exportStatus = "Montaje automático guardado en: $saved"
                                            } catch (error: Exception) {
                                                exportStatus = "No se pudo crear el montaje: ${error.localizedMessage ?: "error desconocido"}"
                                            } finally { exporting = false }
                                        }
                                    }
                                }
                            },
                            enabled = !exporting && clips.size in 2..8,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.AutoAwesome, null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (exporting) "Creando montaje…" else "Crear montaje automático")
                        }
                        Text("Usa de 2 a 8 clips en el orden de la lista. La plantilla aplica formato vertical, cinemático, vlog o limpio; toma hasta 8 segundos de cada clip y une las escenas con fundidos. Si todos los clips tienen audio, lo conserva con transiciones suaves.", color = Muted, fontSize = 10.sp)

                    }
                }

                Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Subtitles, null, tint = Cyan)
                            Spacer(Modifier.width(8.dp))
                            Text("Subtítulos", color = Color.White, fontSize = 18.sp)
                        }
                        Text("Crea subtítulos sincronizados o importa un archivo .srt.", color = Muted, fontSize = 12.sp)
                        Button(
                            onClick = {
                                val source = videoUri
                                when {
                                    source == null -> subtitleStatus = "Primero importa un video."
                                    aiBackendUrl.isBlank() || aiBackendToken.isBlank() -> subtitleStatus = "Configura la URL HTTPS y el token del servidor AI-Editor."
                                    subtitleBusy -> Unit
                                    else -> scope.launch {
                                        subtitleBusy = true
                                        subtitleStatus = "Analizando el audio y creando subtítulos…"
                                        try {
                                            val srt = withContext(Dispatchers.IO) {
                                                AICloudEditor.generateSubtitles(context, source, aiBackendUrl, aiBackendToken)
                                            }
                                            val generated = parseSrt(srt)
                                            if (generated.isEmpty()) {
                                                subtitleStatus = "La transcripción no produjo subtítulos válidos."
                                            } else {
                                                subtitleCues = (subtitleCues + generated).sortedBy { it.startMs }
                                                subtitleStatus = "IA: se añadieron ${generated.size} subtítulos sincronizados. Revisa el texto antes de exportar."
                                            }
                                        } catch (e: Exception) {
                                            subtitleStatus = "No se pudieron generar subtítulos: ${e.localizedMessage ?: "error desconocido"}"
                                        } finally {
                                            subtitleBusy = false
                                        }
                                    }
                                }
                            },
                            enabled = !subtitleBusy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.AutoAwesome, null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (subtitleBusy) "Generando subtítulos…" else "Generar subtítulos con IA")
                        }
                        Text("Detecta automáticamente el idioma hablado. Requiere backend HTTPS con OPENAI_API_KEY; máximo 30 minutos por video.", color = Muted, fontSize = 10.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = subtitleStart, onValueChange = { subtitleStart = it },
                                modifier = Modifier.weight(1f), label = { Text("Inicio (s)") }, singleLine = true)
                            OutlinedTextField(value = subtitleEnd, onValueChange = { subtitleEnd = it },
                                modifier = Modifier.weight(1f), label = { Text("Final (s)") }, singleLine = true)
                        }
                        OutlinedTextField(value = subtitleText, onValueChange = { subtitleText = it },
                            modifier = Modifier.fillMaxWidth(), label = { Text("Texto del subtítulo") }, minLines = 2)
                        Button(onClick = {
                            val start = subtitleStart.toLongOrNull()
                            val end = subtitleEnd.toLongOrNull()
                            if (start == null || end == null || start < 0 || end <= start ||
                                start > Long.MAX_VALUE / 1000 || end > Long.MAX_VALUE / 1000 || subtitleText.isBlank()) {
                                subtitleStatus = "Revisa los tiempos y escribe el texto del subtítulo."
                            } else {
                                subtitleCues = (subtitleCues + SubtitleCue(start * 1000, end * 1000, subtitleText.trim()))
                                    .sortedBy { it.startMs }
                                subtitleText = ""
                                subtitleStatus = "Subtítulo añadido. Total: ${subtitleCues.size}."
                            }
                        }, modifier = Modifier.fillMaxWidth()) { Text("Añadir subtítulo") }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { srtImporter.launch(arrayOf("application/x-subrip", "text/plain", "*/*")) },
                                modifier = Modifier.weight(1f)) { Text("Importar SRT") }
                            OutlinedButton(onClick = { srtExporter.launch("AI-Editor-subtitles.srt") },
                                enabled = subtitleCues.isNotEmpty(), modifier = Modifier.weight(1f)) { Text("Exportar SRT") }
                        }
                        Text(subtitleStatus, color = Muted, fontSize = 11.sp)
                        subtitleCues.forEachIndexed { index, cue ->
                            Surface(color = Color(0xFF0A1220), shape = RoundedCornerShape(8.dp)) {
                                Row(Modifier.fillMaxWidth().padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("${formatSrtTime(cue.startMs)} → ${formatSrtTime(cue.endMs)}", color = Cyan, fontSize = 10.sp)
                                        Text(cue.text, color = Color.White, fontSize = 12.sp)
                                    }
                                    TextButton(onClick = {
                                        subtitleCues = subtitleCues.filterIndexed { cueIndex, _ -> cueIndex != index }
                                        subtitleStatus = "Subtítulo eliminado."
                                    }) { Text("Quitar") }
                                }
                            }
                        }
                    }
                }

                Text("Herramientas", color = Color.White, fontSize = 18.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ToolCard("Cortar", Icons.Default.ContentCut, Modifier.weight(1f))
                    ToolCard("Subtítulos", Icons.Default.Subtitles, Modifier.weight(1f))
                    ToolCard("Música", Icons.Default.MusicNote, Modifier.weight(1f))
                }
                Text(
                    "Fase 10: une todos los clips de la línea de tiempo en un solo MP4, respeta su orden y aplica el recorte al clip activo. Las capas de audio se mezclan durante toda la secuencia.",
                    color = Muted, fontSize = 11.sp
                )
            }
        }
    }
}

@OptIn(UnstableApi::class)
private fun exportTrimmedVideo(
    context: Context,
    clipUris: List<Uri>,
    selectedClipIndex: Int,
    startMs: Long,
    endMs: Long,
    audioUri: Uri?,
    musicVolume: Float,
    outputQuality: String,
    outputBitrate: String,
    titleText: String,
    rotationDegrees: Float,
    zoomScale: Float,
    purpleLook: Boolean,
    slowMotion: Boolean,
    audioTracks: List<Uri> = emptyList(),
    onComplete: (String) -> Unit,
    onError: (String) -> Unit
) {
    try {
        val outputDir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
            ?: context.cacheDir
        val editorDir = File(outputDir, "AI-Editor")
        if (!editorDir.exists()) editorDir.mkdirs()
        val outputFile = File(editorDir, "AI-Editor-${System.currentTimeMillis()}.mp4")

        require(clipUris.isNotEmpty()) { "Añade al menos un clip a la línea de tiempo." }
        require(selectedClipIndex in clipUris.indices) { "El clip activo ya no está disponible." }
        require(startMs >= 0 && endMs > startMs) { "El rango de recorte no es válido." }

        // Each item in this sequence is appended in timeline order. Only the active clip
        // receives the requested trim; the remaining clips keep their full duration.
        val editedItems = clipUris.mapIndexed { index, clipUri ->
            val mediaItem = if (index == selectedClipIndex) {
                MediaItem.Builder()
                    .setUri(clipUri)
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(startMs)
                            .setEndPositionMs(endMs)
                            .build()
                    )
                    .build()
            } else {
                MediaItem.fromUri(clipUri)
            }
            val videoEffects = mutableListOf<androidx.media3.common.Effect>()
            val targetHeight = when (outputQuality) { "4K" -> 2160; "720p" -> 720; else -> 1080 }
            videoEffects += Presentation.createForHeight(targetHeight)
            if (rotationDegrees != 0f || zoomScale != 1f) {
                videoEffects += ScaleAndRotateTransformation.Builder()
                    .setRotationDegrees(rotationDegrees)
                    .setScale(zoomScale, zoomScale)
                    .build()
            }
            if (purpleLook) {
                videoEffects += RgbAdjustment.Builder()
                    .setRedScale(1.08f)
                    .setGreenScale(0.88f)
                    .setBlueScale(1.24f)
                    .build()
            }
            if (titleText.isNotBlank()) {
                val styledTitle = SpannableString(titleText).apply {
                    setSpan(ForegroundColorSpan(android.graphics.Color.WHITE), 0, length, 0)
                }
                val titleOverlay = TextOverlay.createStaticTextOverlay(
                    styledTitle,
                    StaticOverlaySettings.Builder().setBackgroundFrameAnchor(0f, -0.78f).build()
                )
                videoEffects += OverlayEffect(listOf(titleOverlay))
            }
            val itemBuilder = EditedMediaItem.Builder(mediaItem)
                .setEffects(Effects(emptyList(), videoEffects))
            if (slowMotion) {
                val halfSpeedProvider = object : SpeedProvider {
                    override fun getSpeed(timeUs: Long): Float = 0.5f
                    override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
                }
                itemBuilder.setSpeed(halfSpeedProvider)
            }
            itemBuilder.build()
        }
        val videoSequence = EditedMediaItemSequence.withAudioAndVideoFrom(editedItems)

        // Each audio layer is an independent looping sequence mixed with the video track.
        val allAudioTracks = (listOfNotNull(audioUri) + audioTracks).distinct()
        val audioSequences = allAudioTracks.map { trackUri ->
            val musicGain = GainProcessor(DefaultGainProvider.Builder(musicVolume.coerceIn(0f, 1f)).build())
            val musicEffects = Effects(listOf(musicGain), emptyList())
            val musicItem = EditedMediaItem.Builder(MediaItem.fromUri(trackUri))
                .setEffects(musicEffects)
                .build()
            EditedMediaItemSequence.withAudioFrom(listOf(musicItem))
                .buildUpon()
                .setIsLooping(true)
                .build()
        }
        val composition = Composition.Builder(listOf(videoSequence) + audioSequences).build()

        val bitrate = when (outputBitrate) {
            "Eficiente" -> when (outputQuality) { "4K" -> 12_000_000; "720p" -> 2_500_000; else -> 5_000_000 }
            "Alta calidad" -> when (outputQuality) { "4K" -> 28_000_000; "720p" -> 5_000_000; else -> 10_000_000 }
            "Máxima calidad" -> when (outputQuality) { "4K" -> 45_000_000; "720p" -> 8_000_000; else -> 18_000_000 }
            else -> -1
        }
        val encoderFactory = if (bitrate > 0) {
            DefaultEncoderFactory.Builder(context)
                .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).build())
                .build()
        } else {
            DefaultEncoderFactory.Builder(context).build()
        }
        val transformer = Transformer.Builder(context)
            .setEncoderFactory(encoderFactory)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: androidx.media3.transformer.Composition, exportResult: ExportResult) {
                    try {
                        val savedLocation = saveExportToMovies(context, outputFile)
                        outputFile.delete()
                        onComplete(savedLocation)
                    } catch (e: Exception) {
                        onError("El video se exportó, pero no se pudo guardar en la carpeta de videos: ${e.localizedMessage ?: "error de almacenamiento"}. Archivo temporal: ${outputFile.absolutePath}")
                    }
                }
                override fun onError(
                    composition: androidx.media3.transformer.Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    outputFile.delete()
                    onError(exportException.localizedMessage ?: "Error desconocido")
                }
            })
            .build()
        transformer.start(composition, outputFile.absolutePath)
    } catch (e: Exception) {
        onError(e.localizedMessage ?: "No se pudo iniciar la exportación")
    }
}

/** Copies the completed export into the user's Movies/AI-Editor folder on Android 10+. */
private fun saveExportToMovies(context: Context, source: File): String {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, source.name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/AI-Editor")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val destination = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("No se pudo crear el archivo en la galería")
        try {
            resolver.openOutputStream(destination, "w")?.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            } ?: error("No se pudo abrir el destino de guardado")
            val completed = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            resolver.update(destination, completed, null, null)
            return "Galería > Videos > AI-Editor"
        } catch (e: Exception) {
            resolver.delete(destination, null, null)
            throw e
        }
    }
    // Android 7–9: save a durable copy in the app-specific Movies folder.
    val appMovies = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir, "AI-Editor")
    if (!appMovies.exists() && !appMovies.mkdirs()) error("No se pudo crear la carpeta de exportación")
    val destination = File(appMovies, "AI-Editor-${System.currentTimeMillis()}.mp4")
    source.inputStream().use { input -> destination.outputStream().buffered().use { output -> input.copyTo(output) } }
    return destination.absolutePath
}

@Composable
private fun FrameThumbnailStrip(
    context: Context,
    uri: Uri,
    durationMs: Long,
    startSeconds: Float,
    endSeconds: Float,
    enabled: Boolean,
    onSelectSecond: (Float) -> Unit
) {
    var frames by remember(uri, durationMs) { mutableStateOf<List<Pair<Long, Bitmap>>>(emptyList()) }
    var loading by remember(uri, durationMs) { mutableStateOf(true) }

    LaunchedEffect(uri, durationMs) {
        loading = true
        frames = withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val count = 7
                (0 until count).mapNotNull { index ->
                    val timeMs = if (count <= 1) 0L else durationMs.coerceAtLeast(1L) * index / (count - 1)
                    val bitmap = runCatching {
                        val original = retriever.getFrameAtTime(timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        if (original == null) null else {
                            Bitmap.createScaledBitmap(original, 160, 90, true).also { scaled ->
                                if (scaled !== original) original.recycle()
                            }
                        }
                    }.getOrNull()
                    bitmap?.let { timeMs to it }
                }
            } catch (_: Exception) {
                emptyList()
            } finally {
                runCatching { retriever.release() }
            }
        }
        loading = false
    }

    if (loading) {
        Box(
            Modifier.fillMaxWidth().height(66.dp).background(Color(0xFF0A1220), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) { CircularProgressIndicator(modifier = Modifier.size(22.dp), color = Cyan, strokeWidth = 2.dp) }
    } else if (frames.isEmpty()) {
        Text("No se pudieron generar miniaturas para este formato.", color = Muted, fontSize = 10.sp)
    } else {
        Row(Modifier.fillMaxWidth().height(76.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            frames.forEach { (timeMs, bitmap) ->
                val second = timeMs / 1000f
                val selected = second >= startSeconds && second <= endSeconds
                Column(
                    Modifier.weight(1f).fillMaxHeight()
                        .border(1.dp, if (selected) Cyan else Color(0xFF26364C), RoundedCornerShape(6.dp))
                        .background(if (selected) Color(0xFF12365C) else Color(0xFF0A1220), RoundedCornerShape(6.dp))
                        .clickable(enabled = enabled) { onSelectSecond(second.coerceAtMost((durationMs / 1000f - 1f).coerceAtLeast(0f))) }
                        .padding(2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "Fotograma en ${(timeMs / 1000L)} segundos",
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentScale = ContentScale.Crop
                    )
                    Text("${timeMs / 1000L}s", color = if (selected) Cyan else Muted, fontSize = 8.sp, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun VideoPreview(uri: Uri) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val player = remember(uri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(uri))
            prepare()
            playWhenReady = false
        }
    }
    var durationMs by remember(uri) { mutableLongStateOf(0L) }
    var positionMs by remember(uri) { mutableLongStateOf(0L) }
    var playing by remember(uri) { mutableStateOf(false) }
    var dragging by remember(uri) { mutableStateOf(false) }

    DisposableEffect(player) { onDispose { player.release() } }
    LaunchedEffect(player) {
        while (true) {
            durationMs = player.duration.takeIf { it > 0L } ?: durationMs
            if (!dragging) positionMs = player.currentPosition.coerceAtLeast(0L)
            playing = player.isPlaying
            kotlinx.coroutines.delay(200L)
        }
    }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx -> PlayerView(ctx).apply { this.player = player; useController = false; resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT } },
            update = { it.player = player },
            modifier = Modifier.fillMaxWidth().weight(1f)
        )
        Column(Modifier.fillMaxWidth().background(Color(0xFF0A1220)).padding(horizontal = 12.dp, vertical = 5.dp)) {
            Slider(
                value = positionMs.toFloat().coerceIn(0f, durationMs.coerceAtLeast(1L).toFloat()),
                onValueChange = { value -> dragging = true; positionMs = value.toLong() },
                onValueChangeFinished = { player.seekTo(positionMs); dragging = false },
                valueRange = 0f..durationMs.coerceAtLeast(1L).toFloat(),
                enabled = durationMs > 0L,
                colors = SliderDefaults.colors(thumbColor = Cyan, activeTrackColor = Blue, inactiveTrackColor = Muted.copy(alpha = .35f)),
                modifier = Modifier.fillMaxWidth().height(25.dp)
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(formatPlayerTime(positionMs), color = Cyan, fontSize = 10.sp)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { if (player.isPlaying) player.pause() else player.play() }) {
                    Text(if (playing) "PAUSAR" else "REPRODUCIR", color = Color.White, fontSize = 11.sp)
                }
                Spacer(Modifier.weight(1f))
                Text(formatPlayerTime(durationMs), color = Muted, fontSize = 10.sp)
            }
        }
    }
}

private fun formatPlayerTime(milliseconds: Long): String {
    val seconds = (milliseconds.coerceAtLeast(0L) / 1000L)
    return "%02d:%02d".format(seconds / 60L, seconds % 60L)
}

@Composable
private fun ToolCard(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier
) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = Panel)) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 15.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, null, tint = Cyan)
            Spacer(Modifier.height(6.dp))
            Text(label, color = Color.White, fontSize = 11.sp)
        }
    }
}
