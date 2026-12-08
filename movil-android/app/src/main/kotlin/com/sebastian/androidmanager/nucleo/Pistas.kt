// Calidad, códecs, pistas de audio y subtítulos de los videos (antes comun/descargas/ConsultaVideo y OpcionesPistas,
// los mismos de Windows-Manager):
//  - OfertaVideo lee la respuesta de «yt-dlp -J» (qué pistas de audio, subtítulos, calidades y códecs ofrece cada
//    video), como hace Logica/Descargar.sh --pistas en el Manager de Linux.
//  - argumentosEleccion() arma las opciones de yt-dlp para bajar lo elegido, en el formato elegido (MKV, MP4 o WebM),
//    con el mismo selector de formatos que Descargar.sh.
//  - OpcionesPistas dice qué se muestra en la página «Calidad, audio y subtítulos» y en qué orden.
// Sin nada de Android: se prueba en la JVM (NucleoTest).
package com.sebastian.androidmanager.nucleo

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.text.Collator
import java.util.Locale

data class PistaAudio(val idioma: String, val original: Boolean = false)

data class Subtitulo(val idioma: String, val automatico: Boolean = false, val nombre: String = "")

/** Una calidad y códec de video que ofrece el video. */
data class FormatoVideo(val alto: Int, val familia: String)

/** Lo que se eligió (vacío o 0 = sin preferencia: lo de siempre). */
data class Eleccion(
    val audios: List<String> = emptyList(),
    val subtitulos: List<String> = emptyList(),
    val calidad: Int = 0,           // altura máxima; 0 = la mejor
    val vcodec: String = "",
    val acodec: String = "",
    val contenedor: String = "",    // formato del archivo: mkv (o vacío, lo de siempre), mp4 o webm
)

// Los idiomas terminan dentro de opciones de yt-dlp: solo valen códigos simples
private val IDIOMA_VALIDO = Regex("^[A-Za-z0-9][A-Za-z0-9_-]*$")
fun idiomaValido(idioma: String) = IDIOMA_VALIDO.matches(idioma)

class OfertaVideo {
    val audios = LinkedHashMap<String, PistaAudio>()
    val subtitulos = LinkedHashMap<String, Subtitulo>()
    val formatos = mutableListOf<FormatoVideo>()
    val codecsAudio = mutableListOf<String>()

    /** Nada para elegir: una sola pista de audio, sin subtítulos ni calidades informadas. */
    val vacia get() = audios.size < 2 && subtitulos.isEmpty() && formatos.isEmpty()

    fun limpiar() {
        audios.clear(); subtitulos.clear(); formatos.clear(); codecsAudio.clear()
    }

    /** Suma lo que informa la respuesta de «yt-dlp -J» de una URL. Falso si no se entiende. */
    fun agregar(json: String): Boolean {
        val documento = try { JSONObject(json) } catch (_: JSONException) { return false }
        recorrer(documento) { video -> agregarVideo(video) }
        return true
    }

    // Un video o, si la URL era una playlist, sus entradas
    private fun recorrer(informacion: JSONObject, hacer: (JSONObject) -> Unit) {
        if (informacion.optString("_type") == "playlist") {
            val entradas = informacion.optJSONArray("entries") ?: return
            for (i in 0 until entradas.length())
                entradas.optJSONObject(i)?.let { recorrer(it, hacer) }
        } else {
            hacer(informacion)
        }
    }

    private fun agregarVideo(video: JSONObject) {
        // Calidades: las de solo video (se pueden juntar con cualquier audio); si el sitio solo tiene formatos con
        // video y audio juntos, esas
        val soloVideo = mutableListOf<FormatoVideo>()
        val conAudioJunto = mutableListOf<FormatoVideo>()
        fun anotar(lista: MutableList<FormatoVideo>, alto: Int, familia: String) {
            if (familia.isNotEmpty() && alto > 0 && lista.none { it.alto == alto && it.familia == familia })
                lista += FormatoVideo(alto, familia)
        }
        val formatosJson = video.optJSONArray("formats") ?: JSONArray()
        for (i in 0 until formatosJson.length()) {
            val formato = formatosJson.optJSONObject(i) ?: continue
            val vcodec = formato.optString("vcodec")
            val acodec = formato.optString("acodec")
            val conVideo = vcodec.isNotEmpty() && vcodec != "none"
            val conAudio = acodec.isNotEmpty() && acodec != "none"

            // Pistas de audio: los idiomas de los formatos de solo audio. La original es la que yt-dlp marca con la
            // preferencia de idioma más alta (10)
            val idioma = formato.optString("language").takeUnless { formato.isNull("language") } ?: ""
            if (!conVideo && conAudio && idioma.isNotEmpty() && idiomaValido(idioma)) {
                val antes = audios[idioma]
                audios[idioma] = PistaAudio(idioma, (antes?.original ?: false) || formato.optInt("language_preference", 0) >= 10)
            }
            if (conVideo) {
                anotar(if (conAudio) conAudioJunto else soloVideo, formato.optInt("height", 0), familiaVideo(vcodec))
            } else if (conAudio) {
                val familia = familiaAudio(acodec)
                if (familia.isNotEmpty() && familia !in codecsAudio)
                    codecsAudio += familia
            }
        }
        for (f in soloVideo.ifEmpty { conAudioJunto })
            if (formatos.none { it.alto == f.alto && it.familia == f.familia })
                formatos += f

        // Subtítulos: los que subió el autor y los automáticos (si de un idioma hay de los dos, yt-dlp usa el
        // manual). live_chat es el chat de un directo, no un subtítulo.
        val manuales = video.optJSONObject("subtitles") ?: JSONObject()
        val automaticos = video.optJSONObject("automatic_captions") ?: JSONObject()
        for (automatico in listOf(false, true)) {
            val lista = if (automatico) automaticos else manuales
            for (idiomaSub in lista.keys()) {
                if (idiomaSub == "live_chat" || !idiomaValido(idiomaSub) || (automatico && manuales.has(idiomaSub)))
                    continue
                var nombre = ""
                val formatosSub = lista.optJSONArray(idiomaSub) ?: JSONArray()
                for (j in 0 until formatosSub.length()) {
                    nombre = simplificar(formatosSub.optJSONObject(j)?.optString("name") ?: "")
                    if (nombre.isNotEmpty()) break
                }
                val existente = subtitulos[idiomaSub]
                if (existente == null || (existente.automatico && !automatico))
                    subtitulos[idiomaSub] = Subtitulo(idiomaSub, automatico, nombre)
            }
        }
    }
}

/** Como QString::simplified: sin espacios en las puntas y los de adentro de a uno. */
fun simplificar(texto: String) = texto.trim().replace(Regex("\\s+"), " ")

fun familiaVideo(codec: String): String {
    val c = codec.lowercase()
    return when {
        c.startsWith("av01") -> "av1"
        c.startsWith("vp09") || c.startsWith("vp9") -> "vp9"
        c.startsWith("avc1") || c.startsWith("avc3") || c.startsWith("h264") -> "h264"
        c.startsWith("hev1") || c.startsWith("hvc1") || c.startsWith("hevc") || c.startsWith("h265") -> "h265"
        c.startsWith("vp8") -> "vp8"
        else -> ""
    }
}

fun familiaAudio(codec: String): String {
    val c = codec.lowercase()
    return when {
        c.startsWith("opus") -> "opus"
        c.startsWith("mp4a") || c.startsWith("aac") -> "aac"
        c.startsWith("vorbis") -> "vorbis"
        c.startsWith("mp3") -> "mp3"
        c.startsWith("ec-3") || c.startsWith("eac3") -> "eac3"
        c.startsWith("ac-3") || c.startsWith("ac3") -> "ac3"
        c.startsWith("flac") -> "flac"
        else -> ""
    }
}

/** Argumentos de yt-dlp para la consulta de una URL (antes de la URL): -J y un solo video. */
fun argumentosConsulta() = listOf("-J", "--no-warnings", "--no-playlist", "--playlist-items", "1")

private fun filtroVcodec(familia: String) = when (familia) {
    "av1" -> "[vcodec^=av01]"
    "vp9" -> "[vcodec~='^vp0?9']"
    "h264" -> "[vcodec~='^(avc[13]|h264)']"
    "h265" -> "[vcodec~='^(hev1|hvc1|hevc|h265)']"
    "vp8" -> "[vcodec^=vp8]"
    else -> ""
}

private fun filtroAcodec(familia: String) = when (familia) {
    "opus" -> "[acodec=opus]"
    "aac" -> "[acodec~='^(mp4a|aac)']"
    "vorbis" -> "[acodec=vorbis]"
    "mp3" -> "[acodec=mp3]"
    "ac3" -> "[acodec~='^ac-?3']"
    "eac3" -> "[acodec~='^(ec-?3|eac3)']"
    "flac" -> "[acodec=flac]"
    else -> ""
}

// Alternativas con las pistas de audio elegidas (todas dentro del mismo archivo). Un selector con «+» falla entero si
// al video le falta un idioma: por eso van de más a menos idiomas.
private fun conIdiomas(video: String, filtroAudio: String, idiomas: List<String>): String {
    val n = idiomas.size
    val selector = StringBuilder()
    if (n <= 6) {
        // Cada número «mascara» es una combinación (el bit i dice si entra el idioma i)
        for (cantidad in n downTo 1) {
            for (mascara in (1 shl n) - 1 downTo 1) {
                if (Integer.bitCount(mascara) != cantidad) continue
                val alternativa = StringBuilder(video)
                for (i in 0 until n)
                    if ((mascara shr i) and 1 == 1)
                        alternativa.append("+ba[language=").append(idiomas[i]).append(']').append(filtroAudio)
                selector.append(alternativa).append('/')
            }
        }
    } else {
        // Con muchos idiomas las combinaciones son demasiadas: todos juntos o cada uno solo
        selector.append(video)
        for (idioma in idiomas) selector.append("+ba[language=").append(idioma).append(']').append(filtroAudio)
        selector.append('/')
        for (idioma in idiomas) selector.append(video).append("+ba[language=").append(idioma).append(']').append(filtroAudio).append('/')
    }
    return selector.toString()
}

// Lo que entra en cada formato (OpcionesPistas.entraEn), como filtro de yt-dlp. En MP4 también vale un códec que el
// sitio no informa (suele ser un .mp4 de los de siempre); en WebM no, porque si no entra, falla al unir.
private fun compatVideo(contenedor: String) = when (contenedor) {
    "mp4" -> "[vcodec~=?'^(avc[13]|h264|hev1|hvc1|hevc|h265|av01|vp0?9)']"
    "webm" -> "[vcodec~='^(vp0?[89]|av01)']"
    else -> ""
}

private fun compatAudio(contenedor: String) = when (contenedor) {
    "mp4" -> "[acodec~=?'^(mp4a|aac|mp3|opus|flac|ac-?3|ec-?3|eac3)']"
    "webm" -> "[acodec~='^(opus|vorbis)']"
    else -> ""
}

/**
 * Opciones de yt-dlp para un video: formato del archivo (MKV si no se eligió otro), subtítulos incrustados y selector
 * de formatos. Van DESPUÉS de las opciones de siempre (--embed-thumbnail…), porque en WebM la apagan.
 * carpetaSubtitulos: donde quedan los .vtt sueltos (temporal, para que no queden junto al video).
 */
fun argumentosEleccion(eleccion: Eleccion, carpetaSubtitulos: String): List<String> {
    // El formato elegido: une video y audio en él y pasa a él lo que venga en un solo archivo
    val contenedor = OpcionesPistas.contenedor(eleccion.contenedor)
    val argumentos = mutableListOf("--merge-output-format", contenedor, "--remux-video", contenedor)
    when (contenedor) {
        // Que se vea en todos lados (Discord, WhatsApp, celulares): H.264 y AAC antes que lo demás
        "mp4" -> argumentos += listOf("-S", "vcodec:h264,acodec:aac")
        // WebM no lleva carátula: con --embed-thumbnail yt-dlp marca la descarga como fallida
        "webm" -> argumentos += "--no-embed-thumbnail"
    }

    // Subtítulos elegidos: incrustados (se activan desde el reproductor). WebM solo acepta WebVTT
    val subtitulos = eleccion.subtitulos.filter(::idiomaValido)
    if (subtitulos.isNotEmpty()) {
        argumentos += listOf("--write-subs", "--write-auto-subs", "--embed-subs", "--sub-langs", subtitulos.joinToString(","),
            "-o", "subtitle:$carpetaSubtitulos/%(id)s.%(ext)s")
        if (contenedor == "webm") argumentos += listOf("--convert-subs", "vtt")
    }

    // Selector de formatos: de lo más parecido a lo pedido a lo menos (como Descargar.sh). Un códec que no entra en el
    // formato elegido no se tiene en cuenta, y todas las alternativas llevan lo que entra en él.
    val idiomas = eleccion.audios.filter(::idiomaValido)
    val alto = if (eleccion.calidad > 0) "[height<=${eleccion.calidad}]" else ""
    val vcodec = if (OpcionesPistas.entraEn(eleccion.vcodec, contenedor)) filtroVcodec(eleccion.vcodec) else ""
    val acodec = if (OpcionesPistas.entraEn(eleccion.acodec, contenedor)) filtroAcodec(eleccion.acodec) else ""
    val cv = compatVideo(contenedor)
    val ca = compatAudio(contenedor)
    // «bv» y no «bv*»: bv* acepta formatos que ya traen audio y entonces no se les puede sumar otro
    if ((alto + vcodec + acodec + cv).isNotEmpty() || idiomas.isNotEmpty()) {
        val pedido = "bv$alto$vcodec$cv"
        val soloAlto = "bv$alto$cv"
        val selector = StringBuilder()
        if (idiomas.isNotEmpty()) {
            selector.append(conIdiomas(pedido, acodec + ca, idiomas))
            if ((vcodec + acodec).isNotEmpty())
                selector.append(conIdiomas(soloAlto, ca, idiomas))
            argumentos += "--audio-multistreams"
        }
        if (acodec.isNotEmpty()) selector.append(pedido).append("+ba").append(acodec).append(ca).append('/')
        selector.append(pedido).append("+ba").append(ca).append('/')
        if ((alto + vcodec).isNotEmpty()) selector.append("b").append(alto).append(vcodec).append(cv).append(ca).append('/')   // video y audio juntos (algunos sitios)
        if (vcodec.isNotEmpty()) selector.append(soloAlto).append("+ba").append(ca).append('/')
        if (alto.isNotEmpty() && vcodec.isNotEmpty()) selector.append("b").append(alto).append(cv).append(ca).append('/')
        argumentos += listOf("-f", "${selector}bv*$cv+ba$ca/b$cv$ca")
    }
    return argumentos
}

/** El error de yt-dlp, explicado si es por el formato elegido (WebM sin VP9/AV1 y Opus). */
fun explicarFallo(mensaje: String, contenedor: String): String =
    if (OpcionesPistas.contenedor(contenedor) == "webm" && "Requested format is not available" in mensaje)
        "Este video no viene en VP9 o AV1 con Opus, así que no entra en WebM: bajalo en MKV o MP4."
    else mensaje

/** Qué se muestra en la página «Calidad, audio y subtítulos» y en qué orden (los mismos textos que en Windows). */
object OpcionesPistas {
    /** Una fila con casilla de las listas de audio o subtítulos, ya en el orden en que se muestra. */
    data class FilaIdioma(val texto: String, val idioma: String, val ayuda: String = "", val secundario: Boolean = false)

    private val ORDEN_VIDEO = listOf("av1", "vp9", "h265", "h264", "vp8")
    private val ORDEN_AUDIO = listOf("opus", "aac", "eac3", "ac3", "flac", "vorbis", "mp3")

    /** El idioma del sistema (sus pistas y subtítulos van arriba); se puede cambiar en las pruebas. */
    var idiomaSistema: () -> String = { Locale.getDefault().language }

    private fun idiomaDe(codigo: String) = Locale(codigo.substringBefore('-')).language

    private fun delSistema(codigo: String): Boolean {
        val sistema = idiomaSistema()
        return sistema.isNotEmpty() && idiomaDe(codigo).equals(sistema, ignoreCase = true)
    }

    /** Nombre en inglés de un código de idioma («Spanish (Latin America)» para es-419), como Qt y yt-dlp. */
    fun nombreIdioma(codigo: String): String {
        val partes = codigo.split('-')
        val base = partes[0]
        if (base.isEmpty()) return ""
        val nombre = Locale(base).getDisplayLanguage(Locale.ENGLISH)
        if (nombre.isEmpty() || nombre.equals(base, ignoreCase = true)) return ""
        val salida = StringBuilder(nombre)
        // Lo que sigue al idioma puede ser una escritura (zh-Hans) o un país o región (pt-BR)
        for (parte in partes.drop(1)) {
            if (parte.length == 4 && parte.all { it.isLetter() }) {
                val escritura = runCatching { Locale.Builder().setScript(parte).build().getDisplayScript(Locale.ENGLISH) }.getOrNull()
                if (!escritura.isNullOrEmpty() && !escritura.equals(parte, ignoreCase = true)) salida.append(" (").append(escritura).append(')')
            } else if ((parte.length == 2 && parte.all { it.isLetter() }) || (parte.length == 3 && parte.all { it in '0'..'9' })) {
                val territorio = Locale("", parte.uppercase()).getDisplayCountry(Locale.ENGLISH)
                if (territorio.isNotEmpty() && !territorio.equals(parte, ignoreCase = true)) salida.append(" (").append(territorio).append(')')
            }
        }
        return salida.toString()
    }

    fun nombreCodec(familia: String) = when (familia) {
        "av1" -> "AV1"
        "vp9" -> "VP9"
        "h264" -> "H.264 (AVC)"
        "h265" -> "H.265 (HEVC)"
        "vp8" -> "VP8"
        "opus" -> "Opus"
        "aac" -> "AAC"
        "vorbis" -> "Vorbis"
        "mp3" -> "MP3"
        "ac3" -> "AC-3 (Dolby Digital)"
        "eac3" -> "E-AC-3 (Dolby Digital Plus)"
        "flac" -> "FLAC"
        else -> familia
    }

    private fun ordenar(filas: List<Pair<Int, FilaIdioma>>): List<FilaIdioma> {
        val colador = Collator.getInstance()
        return filas.sortedWith { a, b -> if (a.first != b.first) a.first.compareTo(b.first) else colador.compare(a.second.texto, b.second.texto) }
            .map { it.second }
    }

    /**
     * Pistas de audio: primero la original, después las del idioma del sistema y después el resto por nombre. En ese
     * orden quedan en el archivo (la primera marcada es la que suena por defecto).
     */
    fun filasAudio(audios: Collection<PistaAudio>): List<FilaIdioma> = ordenar(audios.map { audio ->
        val nombre = nombreIdioma(audio.idioma)
        var texto = if (nombre.isEmpty()) audio.idioma else "$nombre [${audio.idioma}]"
        if (audio.original) texto += " — original"
        else if (audio.idioma.endsWith("-desc")) texto += " — audiodescripción"
        (if (audio.original) 0 else if (delSistema(audio.idioma)) 1 else 2) to FilaIdioma(texto, audio.idioma)
    })

    /**
     * Subtítulos: primero los que subió el autor; después los automáticos, empezando por los del idioma original y
     * los traducidos al idioma del sistema. Las demás traducciones automáticas (YouTube ofrece más de cien) quedan
     * marcadas como secundarias.
     */
    fun filasSubtitulos(subtitulos: Collection<Subtitulo>): List<FilaIdioma> = ordenar(subtitulos.map { s ->
        val nombre = s.nombre.ifEmpty { nombreIdioma(s.idioma) }
        var texto = if (nombre.isEmpty()) s.idioma else "$nombre [${s.idioma}]"
        var grupo = 0
        if (s.automatico) {
            texto += " — automático"
            grupo = if (s.idioma.endsWith("-orig")) 1 else if (delSistema(s.idioma)) 2 else 3
        }
        grupo to FilaIdioma(texto, s.idioma, s.nombre, grupo == 3)
    })

    /** Calidades que ofrecen los videos, de mayor a menor (sin repetir). */
    fun calidades(formatos: List<FormatoVideo>) = formatos.map { it.alto }.distinct().sortedDescending()

    fun textoCalidad(alto: Int) = when {
        alto == 0 -> "La mejor"
        alto >= 2160 -> "${alto}p (4K)"
        else -> "${alto}p"
    }

    /** Códecs que ofrecen, de más eficiente a más compatible. */
    fun familiasVideo(formatos: List<FormatoVideo>) = ORDEN_VIDEO.filter { f -> formatos.any { it.familia == f } }
    fun familiasAudio(codecsAudio: List<String>) = ORDEN_AUDIO.filter { it in codecsAudio }

    private fun enEseAlto(alto: Int, formatos: List<FormatoVideo>) = formatos.filter { alto == 0 || it.alto == alto }.map { it.familia }

    /**
     * Con una calidad elegida, los códecs de video que no existen en ella se marcan: si se eligen igual, se baja ese
     * códec en la calidad más cercana por debajo (o la calidad con otro códec), nunca falla.
     */
    fun textoCodecVideo(familia: String, alto: Int, formatos: List<FormatoVideo>, contenedor: String = ""): String = when {
        !entraEn(familia, contenedor) -> "${nombreCodec(familia)} — no entra en ${nombreContenedor(contenedor)}"
        alto == 0 || familia in enEseAlto(alto, formatos) -> nombreCodec(familia)
        else -> "${nombreCodec(familia)} — no está en ${alto}p"
    }

    /** Lo mismo para un códec de audio (solo avisa si no entra en el formato elegido). */
    fun textoCodecAudio(familia: String, contenedor: String): String =
        if (entraEn(familia, contenedor)) nombreCodec(familia) else "${nombreCodec(familia)} — no entra en ${nombreContenedor(contenedor)}"

    /** Lo que se va a bajar con esa calidad, ese códec y ese formato (texto de debajo de las opciones). */
    fun explicacion(alto: Int, vcodec: String, formatos: List<FormatoVideo>, contenedor: String = ""): String {
        val c = contenedor(contenedor)
        return when {
            vcodec.isNotEmpty() && entraEn(vcodec, c) && alto != 0 && vcodec !in enEseAlto(alto, formatos) ->
                "Se baja ${nombreCodec(vcodec)} en la mejor calidad que tenga por debajo de ${alto}p."
            c == "mp4" -> "El archivo queda en MP4. Con «Cualquiera» se prefiere H.264 y AAC, que se ven en todos lados " +
                "(en YouTube, H.264 llega hasta 1080p)."
            c == "webm" -> "El archivo queda en WebM: solo VP9, AV1 o VP8 con Opus o Vorbis. Si un video no los tiene, " +
                "no se puede bajar así."
            else -> "El archivo queda en MKV. Si un video no tiene lo elegido, se baja lo más parecido."
        }
    }

    // ── Formato del archivo (contenedor), como en comun-qt ──

    /** mkv (lo de siempre: entra todo), mp4 o webm. Vacío o desconocido cuenta como mkv. */
    fun contenedor(pedido: String) = if (pedido == "mp4" || pedido == "webm") pedido else "mkv"
    fun nombreContenedor(pedido: String) = when (contenedor(pedido)) { "webm" -> "WebM"; "mp4" -> "MP4"; else -> "MKV" }
    val CONTENEDORES = listOf("mkv", "mp4", "webm")

    private val ENTRA_MP4 = setOf("h264", "h265", "av1", "vp9", "aac", "mp3", "opus", "flac", "ac3", "eac3")
    private val ENTRA_WEBM = setOf("vp9", "av1", "vp8", "opus", "vorbis")

    /** Si un códec (de video o de audio) puede ir dentro de ese formato sin convertirlo. MKV acepta todo. */
    fun entraEn(familia: String, contenedor: String): Boolean = familia.isEmpty() || when (contenedor(contenedor)) {
        "mp4" -> familia in ENTRA_MP4
        "webm" -> familia in ENTRA_WEBM
        else -> true
    }

    /** Una ventaja (bueno) o desventaja de un formato. */
    data class Punto(val bueno: Boolean, val texto: String)
    /** Una tarjeta para elegir el formato, como las de «Elegí un reproductor» de Bodrio. */
    data class TarjetaContenedor(val id: String, val nombre: String, val descripcion: String, val puntos: List<Punto>,
                                 val recomendado: Boolean = false)

    val TARJETAS = listOf(
        TarjetaContenedor("mkv", "MKV", "Lo de siempre: guarda todo tal como viene.", listOf(
            Punto(true, "Entra cualquier calidad, códec, audio y subtítulo"),
            Punto(true, "Varios idiomas de audio y subtítulos en un solo archivo"),
            Punto(false, "En Discord y WhatsApp no se ve: hay que descargarlo"),
            Punto(false, "Algunos celulares y televisores no lo abren")), recomendado = true),
        TarjetaContenedor("mp4", "MP4", "El más compatible: se ve en todos lados.", listOf(
            Punto(true, "Se ve directo en Discord, WhatsApp y el navegador"),
            Punto(true, "Lo abren todos los celulares, televisores y programas"),
            Punto(true, "También lleva varios audios y subtítulos"),
            Punto(false, "Prefiere H.264: en YouTube, hasta 1080p"))),
        TarjetaContenedor("webm", "WebM", "El formato libre de la web.", listOf(
            Punto(true, "Se ve directo en Discord y el navegador"),
            Punto(true, "Guarda la mejor calidad de YouTube (VP9 o AV1)"),
            Punto(false, "Algunos celulares y programas no lo abren"),
            Punto(false, "Sin carátula, y no sirve si el video no viene en VP9 o AV1"))),
    )
}
