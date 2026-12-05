// Calidad, códecs, pistas de audio y subtítulos de los videos (antes comun/descargas/ConsultaVideo y OpcionesPistas,
// los mismos de Windows-Manager):
//  - OfertaVideo lee la respuesta de «yt-dlp -J» (qué pistas de audio, subtítulos, calidades y códecs ofrece cada
//    video), como hace Logica/Descargar.sh --pistas en el Manager de Linux.
//  - argumentosEleccion() arma las opciones de yt-dlp para bajar lo elegido, siempre en MKV, con el mismo selector de
//    formatos que Descargar.sh.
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

/**
 * Opciones de yt-dlp para un video: MKV, subtítulos incrustados y selector de formatos.
 * carpetaSubtitulos: donde quedan los .vtt sueltos (temporal, para que no queden junto al video).
 */
fun argumentosEleccion(eleccion: Eleccion, carpetaSubtitulos: String): List<String> {
    // Los videos siempre en MKV: une video y audio en MKV y pasa a MKV lo que venga en un solo archivo
    val argumentos = mutableListOf("--merge-output-format", "mkv", "--remux-video", "mkv")

    // Subtítulos elegidos: incrustados (se activan desde el reproductor)
    val subtitulos = eleccion.subtitulos.filter(::idiomaValido)
    if (subtitulos.isNotEmpty())
        argumentos += listOf("--write-subs", "--write-auto-subs", "--embed-subs", "--sub-langs", subtitulos.joinToString(","),
            "-o", "subtitle:$carpetaSubtitulos/%(id)s.%(ext)s")

    // Selector de formatos: de lo más parecido a lo pedido a lo menos (como Descargar.sh)
    val idiomas = eleccion.audios.filter(::idiomaValido)
    val alto = if (eleccion.calidad > 0) "[height<=${eleccion.calidad}]" else ""
    val vcodec = filtroVcodec(eleccion.vcodec)
    val acodec = filtroAcodec(eleccion.acodec)
    // «bv» y no «bv*»: bv* acepta formatos que ya traen audio y entonces no se les puede sumar otro
    if ((alto + vcodec + acodec).isNotEmpty() || idiomas.isNotEmpty()) {
        val pedido = "bv$alto$vcodec"
        val soloAlto = "bv$alto"
        val selector = StringBuilder()
        if (idiomas.isNotEmpty()) {
            selector.append(conIdiomas(pedido, acodec, idiomas))
            if ((vcodec + acodec).isNotEmpty())
                selector.append(conIdiomas(soloAlto, "", idiomas))
            argumentos += "--audio-multistreams"
        }
        if (acodec.isNotEmpty()) selector.append(pedido).append("+ba").append(acodec).append('/')
        selector.append(pedido).append("+ba/")
        if ((alto + vcodec).isNotEmpty()) selector.append("b").append(alto).append(vcodec).append('/')   // video y audio juntos (algunos sitios)
        if (vcodec.isNotEmpty()) selector.append(soloAlto).append("+ba/")
        if (alto.isNotEmpty() && vcodec.isNotEmpty()) selector.append("b").append(alto).append('/')
        argumentos += listOf("-f", selector.toString() + "bv*+ba/b")
    }
    return argumentos
}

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
    fun textoCodecVideo(familia: String, alto: Int, formatos: List<FormatoVideo>): String =
        if (alto == 0 || familia in enEseAlto(alto, formatos)) nombreCodec(familia)
        else "${nombreCodec(familia)} — no está en ${alto}p"

    /** Lo que se va a bajar con esa calidad y ese códec (texto de debajo de las opciones). */
    fun explicacion(alto: Int, vcodec: String, formatos: List<FormatoVideo>): String =
        if (vcodec.isNotEmpty() && alto != 0 && vcodec !in enEseAlto(alto, formatos))
            "Se baja ${nombreCodec(vcodec)} en la mejor calidad que tenga por debajo de ${alto}p."
        else "El archivo queda en MKV. Si un video no tiene lo elegido, se baja lo más parecido."
}
