package com.aieditor.app

/**
 * Local instruction interpreter for AI Auto-Editor.
 * It does not pretend to be a generative video model: it maps natural-language
 * requests to editing controls that this app can currently apply during export.
 */
data class AIEditPlan(
    val message: String,
    val summary: String,
    val startSeconds: Long? = null,
    val endSeconds: Long? = null,
    val suggestedTitle: String? = null,
    val zoom: Float? = null,
    val rotation: Float? = null,
    val quality: String? = null,
    val transition: String? = null,
    val musicRequested: Boolean = false,
    val slowMotionRequested: Boolean = false,
    val purpleLookRequested: Boolean = false,
    val voiceRequested: Boolean = false,
    val backgroundRemovalRequested: Boolean = false,
    val cinematicEffectsRequested: Boolean = false
)

object AIEditPlanner {
    fun createPlan(instruction: String): AIEditPlan {
        val text = instruction.lowercase().trim()
        val actions = mutableListOf<String>()
        val notYetSupported = mutableListOf<String>()
        var start: Long? = null
        var end: Long? = null

        val rangePatterns = listOf(
            Regex("""desde\s+(?:el\s+)?(?:segundo|segundos|s)\s*(\d+)\s+hasta\s+(?:el\s+)?(?:segundo|segundos|s)\s*(\d+)"""),
            Regex("""(?:de|del)\s+(?:segundo|segundos)\s*(\d+)\s+(?:al|hasta el)\s+(?:segundo|segundos)\s*(\d+)"""),
            Regex("""(\d+)\s*(?:s|segundos?)\s*(?:a|hasta|-)\s*(\d+)\s*(?:s|segundos?)""")
        )
        val range = rangePatterns.firstNotNullOfOrNull { it.find(text) }
        if (range != null) {
            val a = range.groupValues[1].toLongOrNull()
            val b = range.groupValues[2].toLongOrNull()
            if (a != null && b != null && b > a) {
                start = a
                end = b
                actions += "• Recorte preparado: desde $a s hasta $b s."
            }
        }

        val cinematic = listOf("cinematográfico", "cinematografico", "cinematic", "épico", "epico", "profesional").any(text::contains)
        val minecraft = text.contains("minecraft")
        val purple = listOf("morado", "morados", "púrpura", "purpura", "violeta", "purple").any(text::contains)
        val wantsZoom = listOf("zoom", "acercamiento", "acercar", "zooms").any(text::contains)
        val wantsMusic = listOf("música", "musica", "canción", "cancion", "banda sonora", "soundtrack").any(text::contains)
        val wantsSlowMotion = listOf("cámara lenta", "camara lenta", "slow motion", "ralentiza", "ralentizado").any(text::contains)
        val wantsVoice = listOf("voz en off", "voz ia", "voz artificial", "generar voz", "genera voz", "agrega voz", "añade voz", "narración", "narracion", "locución", "locucion", "voice over", "ai voice").any(text::contains)
        val wantsBackgroundRemoval = listOf("quitar el fondo", "eliminar el fondo", "elimina el fondo", "remover el fondo", "remueve el fondo", "borrar el fondo", "sin fondo", "remove background", "background removal").any(text::contains)
        val wantsTransitions = listOf("transición", "transiciones", "transicion", "transitions").any(text::contains)

        val title = when {
            minecraft && cinematic -> "MINECRAFT CINEMATIC"
            cinematic -> "CINEMATIC"
            else -> null
        }
        if (title != null) actions += "• Título sugerido: $title (se puede editar antes de exportar)."

        val zoom = if (wantsZoom || cinematic) 1.18f else null
        if (zoom != null) actions += "• Zoom ${"%.2f".format(java.util.Locale.US, zoom)}x: se aplicará al exportar."

        val quality = if (listOf("4k", "ultra hd", "ultrahd").any(text::contains)) "4K"
            else if (listOf("1080", "full hd", "fullhd").any(text::contains)) "1080p" else null
        if (quality != null) actions += "• Resolución solicitada: $quality (depende de la capacidad del dispositivo y del video original)."

        val transition = if (wantsTransitions) {
            when {
                text.contains("fundido") || text.contains("fade") -> "Fundido"
                text.contains("deslizar") || text.contains("slide") -> "Deslizar"
                else -> "Zoom"
            }
        } else null
        if (transition != null) notYetSupported += "La transición $transition queda seleccionada como preferencia; el renderizado de transiciones entre clips aún requiere una fase adicional."

        if (wantsMusic) {
            actions += "• Música solicitada: elige una pista en Música y audio; no se descargará música automáticamente."
        }
        if (wantsSlowMotion) actions += "• Cámara lenta: se aplicará a 0.5x durante la exportación."
        if (wantsVoice) notYetSupported += "La generación de voz IA requiere integrar un proveedor de voz."
        if (wantsBackgroundRemoval) notYetSupported += "La eliminación automática del fondo requiere un modelo de segmentación."
        if (purple) actions += "• Color morado: se aplicará una gradación RGB violeta durante la exportación."
        if (cinematic) notYetSupported += "El análisis inteligente de escenas y los efectos cinematográficos avanzados requieren un modelo de video."

        if (listOf("subtítulo", "subtitulos", "subtítulos", "caption").any(text::contains)) {
            actions += "• Puedes añadir subtítulos manuales o importar un archivo SRT en la sección Subtítulos."
        }
        if (text.contains("vertical") || text.contains("reel") || text.contains("tiktok") || text.contains("9:16")) {
            notYetSupported += "El encuadre vertical automático 9:16 todavía no se aplica al exportar."
        }

        if (actions.isEmpty() && notYetSupported.isEmpty()) {
            actions += "• Instrucción recibida: $instruction"
            actions += "• No se detectaron ajustes automáticos compatibles; revisa el plan antes de aplicarlo."
        }

        val report = buildString {
            append("PLAN DE AI AUTO-EDITOR\n\n")
            if (actions.isNotEmpty()) append(actions.joinToString("\n"))
            if (notYetSupported.isNotEmpty()) {
                append("\n\nREQUIERE UNA INTEGRACIÓN ADICIONAL\n")
                append(notYetSupported.distinct().joinToString("\n") { "• $it" })
            }
            append("\n\nEl análisis de contenido visual por un modelo generativo y las transiciones reales entre clips no están conectados en esta versión. Revisa los ajustes antes de exportar.")
        }
        return AIEditPlan(
            message = "He analizado tu instrucción y preparé los ajustes compatibles. Revisa qué se aplicará y qué necesita una integración adicional.",
            summary = report,
            startSeconds = start,
            endSeconds = end,
            suggestedTitle = title,
            zoom = zoom,
            quality = quality,
            transition = transition,
            musicRequested = wantsMusic,
            slowMotionRequested = wantsSlowMotion,
            purpleLookRequested = purple,
            voiceRequested = wantsVoice,
            backgroundRemovalRequested = wantsBackgroundRemoval,
            cinematicEffectsRequested = cinematic || purple
        )
    }
}
