// «Videos» y «Música»: la misma lógica con dos modos. Hace lo mismo que Logica/Descargar.sh en el Manager de Linux: las
// mismas opciones de yt-dlp y una URL por vez, leyendo el avance de su salida.
//
// Dos formas de bajar:
//  - Con el servidor (de entrada): la notebook baja con yt-dlp y las cookies de su LibreWolf (descargas_web.py, en
//    /descargar-videos/ y /descargar-musica/) y el celular trae los archivos terminados. Las cookies nunca salen del
//    servidor. Es la API que usan también esas páginas:
//      POST api/consulta {url}            lo que ofrece el video (para elegir calidad, audio y subtítulos)
//      POST api/trabajos {urls, ...}      empieza la descarga → {id}
//      GET  api/trabajos/ID               cómo va y qué archivos ya terminaron
//      GET  api/trabajos/ID/archivos/CARPETA/NOMBRE   (y miniaturas/CARPETA/NOMBRE.jpg)
//      POST api/trabajos/ID/cancelar
//  - En el celular: yt-dlp acá mismo, sin cookies (por si el servidor no anda).
// En los dos casos los archivos quedan en las mismas carpetas (Music/Artista/…, Movies/Yt-dlp/Canal/…).
//
// Propiedades (las lee PaginaDescargas): musica, urls, plataforma, carpeta, playlist, usarServidor, elegirPistas,
// ocupada, estado, tipoEstado (0 info, 1 éxito, 2 error), mostrarProgreso, progresoArchivo, hechas, total, avisos,
// cantidadAvisos, cantidadFallidas. Lo bajado está en [descargados] y lo que se puede elegir en [pistas].
package com.sebastian.androidmanager.logica

import com.sebastian.androidmanager.base.Ajustes
import com.sebastian.androidmanager.base.Objeto
import com.sebastian.androidmanager.base.Plataforma
import com.sebastian.androidmanager.base.Proceso
import com.sebastian.androidmanager.base.Red
import com.sebastian.androidmanager.base.Temporizador
import com.sebastian.androidmanager.nucleo.Eleccion
import com.sebastian.androidmanager.nucleo.HistorialDescargas
import com.sebastian.androidmanager.nucleo.HistorialDescargas.Entrada
import com.sebastian.androidmanager.nucleo.OfertaVideo
import com.sebastian.androidmanager.nucleo.OpcionesPistas
import com.sebastian.androidmanager.nucleo.TrabajoServidor
import com.sebastian.androidmanager.nucleo.TrabajoServidor.nombreSeguro
import com.sebastian.androidmanager.nucleo.TrabajoServidor.terminado
import com.sebastian.androidmanager.nucleo.argumentosConsulta
import com.sebastian.androidmanager.nucleo.argumentosEleccion
import com.sebastian.androidmanager.nucleo.explicarFallo
import com.sebastian.comun.red.ConfigServidor
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.Locale

/** Lo que se bajó: nombre, ruta del archivo y su miniatura (filas: nombre, ruta, miniatura como «file://…»). */
class Descargados(nombre: String, private val alCambiar: () -> Unit) : Objeto(nombre) {
    var entradas: List<Entrada> = emptyList()
        private set

    init { publicar() }

    private fun publicar() {
        this["filas"] = entradas.map {
            mapOf("nombre" to it.nombre, "ruta" to it.ruta, "miniatura" to (if (it.miniatura.isEmpty()) "" else "file://" + it.miniatura))
        }
        this["cantidad"] = entradas.size
    }

    private fun cambiar(nuevas: List<Entrada>) {
        entradas = nuevas
        publicar()
        alCambiar()
    }

    /** Lo último bajado va arriba. */
    fun agregar(nombre: String, ruta: String, miniatura: String) = cambiar(listOf(Entrada(nombre, ruta, miniatura)) + entradas)
    fun quitar(fila: Int) { if (fila in entradas.indices) cambiar(entradas.filterIndexed { i, _ -> i != fila }) }
    fun insertar(fila: Int, e: Entrada) = cambiar(entradas.toMutableList().apply { add(fila.coerceIn(0, size), e) })
    fun cargar(nuevas: List<Entrada>) = cambiar(nuevas)
    fun ruta(fila: Int) = entradas.getOrNull(fila)?.ruta ?: ""
}

/** Lo que muestra «Calidad, audio y subtítulos»: las opciones de los videos consultados, ordenadas. */
class ModeloPistas(nombre: String) : Objeto(nombre) {
    private var formatos = emptyList<com.sebastian.androidmanager.nucleo.FormatoVideo>()

    init { cargar(OfertaVideo()) }

    fun cargar(oferta: OfertaVideo) {
        formatos = oferta.formatos.toList()
        // calidades: [{texto, valor}], valor 0 = la mejor. Si el sitio no informó calidades, no hay nada que elegir
        this["calidades"] = if (formatos.isEmpty()) emptyList() else
            (listOf(0) + OpcionesPistas.calidades(formatos)).map { mapOf("texto" to OpcionesPistas.textoCalidad(it), "valor" to it) }
        this["codecsVideo"] = listOf("") + OpcionesPistas.familiasVideo(formatos)       // "" = cualquiera
        this["codecsAudio"] = listOf(mapOf("texto" to "Cualquiera", "valor" to "")) +
            OpcionesPistas.familiasAudio(oferta.codecsAudio).map { mapOf("texto" to OpcionesPistas.nombreCodec(it), "valor" to it) }
        this["audios"] = OpcionesPistas.filasAudio(oferta.audios.values).map { mapOf("texto" to it.texto, "idioma" to it.idioma) }
        val subtitulos = OpcionesPistas.filasSubtitulos(oferta.subtitulos.values)
        this["subtitulos"] = subtitulos.map { mapOf("texto" to it.texto, "idioma" to it.idioma, "secundario" to it.secundario) }
        this["secundarios"] = subtitulos.count { it.secundario }     // traducciones automáticas ocultas
    }

    /** Nombre de un códec de video, avisando si no está en la calidad elegida o no entra en el formato. */
    fun textoCodecVideo(familia: String, alto: Int, contenedor: String) =
        if (familia.isEmpty()) "Cualquiera" else OpcionesPistas.textoCodecVideo(familia, alto, formatos, contenedor)

    /** Qué se va a bajar con esa calidad, ese códec y ese formato. */
    fun explicacion(alto: Int, vcodec: String, contenedor: String) = OpcionesPistas.explicacion(alto, vcodec, formatos, contenedor)
}

class Descargas(val musica: Boolean, private val herramientas: Herramientas) : Objeto(if (musica) "Musica" else "Videos") {
    companion object {
        private const val ALMACENAMIENTO = "/sdcard"
        const val INFO = 0
        const val EXITO = 1
        const val ERROR = 2
    }

    /** Sistema mira cuándo empieza o termina una tarea y cómo va (para el servicio y su notificación). */
    var alCambiarOcupada: (() -> Unit)? = null
    var alCambiarProgreso: (() -> Unit)? = null

    val descargados = Descargados("$nombre.descargados") { guardarHistorial() }
    val pistas = ModeloPistas("$nombre.pistas")
    private val proceso = Proceso(if (musica) "musica" else "videos")

    // El formulario
    private val urls get() = texto("urls")
    private val plataforma get() = entero("plataforma")
    private val carpeta get() = texto("carpeta")
    private val playlist get() = bool("playlist")
    val usarServidor get() = bool("usarServidor")
    private val elegirPistas get() = bool("elegirPistas")

    val ocupada get() = bool("ocupada")
    val estado get() = texto("estado")
    val tipoEstado get() = entero("tipoEstado")
    val progresoArchivo get() = entero("progresoArchivo", -1)
    val hechas get() = entero("hechas")
    val total get() = entero("total")

    private val avisos = mutableListOf<String>()
    private var cola = mutableListOf<String>()
    private var indice = 0
    private var listas = 0
    private var fallidas = 0
    private var miniaturasGuardadas = 0
    private var actualizando = false
    private var consultando = false          // paso previo: «yt-dlp -J» de cada URL
    private var esperandoEleccion = false    // la página de elección está abierta
    private var urlsPedidas = listOf<String>()   // todas las URL de esta descarga (la consulta no las consume)
    private val oferta = OfertaVideo()       // lo que ofrecen (suma de las consultas)
    private var eleccion = Eleccion()        // lo elegido (vacío: lo de siempre, en MKV)
    private var cancelado = false
    private var archivoActual = ""
    private var mensajeError = ""
    private var ultimoPorcentaje = ""

    // Con el servidor
    private var remoto = false
    private var vueltaRemota = 0             // cambia en cada descarga: las respuestas de una anterior se ignoran
    private var trabajoRemoto = ""           // id del trabajo en el servidor (vacío: todavía no se creó)
    private var estadoRemoto = ""            // en cola, descargando, listo, error, cancelado, perdido
    private var ultimoRemoto = JSONObject()
    private val temporizadorRemoto = Temporizador(1500) { remotoPreguntar() }
    private val temporizadorTransferencia = Temporizador(500, repetir = true) { remotoMostrarTransferencia() }
    private var fallosSeguidos = 0
    private val porBajar = mutableListOf<TrabajoServidor.Archivo>()
    private val vistos = HashSet<String>()
    private var trayendo = false
    private var enCamino = TrabajoServidor.Archivo("", "")
    private var rutaEnCamino = ""
    private var traidosFallidos = 0

    // Historial, «Reintentar» y «Deshacer»
    private var urlsFallidas = listOf<String>()
    private val fallidasNuevas = mutableListOf<String>()
    private data class Borrado(val entrada: Entrada, val escondida: String, val fila: Int)
    private val borrados = mutableListOf<Borrado>()
    private var papeleraPendiente = listOf<String>()

    init {
        this["musica"] = musica
        this["titulo"] = if (musica) "Descargar música" else "Descargar videos"
        this["urls"] = ""
        this["plataforma"] = 0
        this["carpeta"] = "$ALMACENAMIENTO/Movies"
        this["playlist"] = false
        this["usarServidor"] = Ajustes.bool(Ajustes.DESCARGAS_SERVIDOR, true)
        // Se recuerda: quien siempre quiere MP4 (para Discord) la prende una sola vez
        this["elegirPistas"] = !musica && Ajustes.bool(Ajustes.DESCARGAS_ELEGIR, false)
        this["ocupada"] = false
        this["estado"] = ""
        this["tipoEstado"] = INFO
        this["mostrarProgreso"] = false
        this["progresoArchivo"] = -1
        this["hechas"] = 0
        this["total"] = 0
        publicarAvisos()
        this["cantidadFallidas"] = 0
        // Hasta la 1.12.0 la lista era solo de esa sesión y sus miniaturas estaban en la caché
        File(herramientas.temporal(), if (musica) "lista-musica" else "lista-videos").deleteRecursively()
        cargarHistorial()

        proceso.alRenglon = { procesarLinea(it.trim()) }
        proceso.alTerminar = { codigo, porSenal -> terminoProceso(codigo, porSenal) }
        proceso.alFallarInicio = { error ->
            anotar("× No se pudo ejecutar yt-dlp: $error")
            for (url in urlsPedidas.drop(maxOf(0, indice - 1))) anotarFallida(url)
            cola.clear()
            fallidas += maxOf(1, total - indice)
            consultando = false
            finalizar()
        }
    }

    override fun alEscribir(clave: String, valor: Any?) {
        if (clave == "usarServidor") {
            if (ocupada) { this["usarServidor"] = !(valor as Boolean); return }
            Ajustes.poner(Ajustes.DESCARGAS_SERVIDOR, valor == true)
        }
        if (clave == "elegirPistas" && !musica)
            Ajustes.poner(Ajustes.DESCARGAS_ELEGIR, valor == true)
    }

    /** Al cerrar la app: corta lo que haya sin esperar. */
    fun cortarAlSalir() {
        cancelar()
        proceso.matar()
        confirmarBorrados()    // lo borrado con «Deshacer» todavía disponible se borra ahora
    }

    // Música va a Music; YouTube a Movies/Yt-dlp; redes sociales a la carpeta elegida
    private fun destino(): String = when {
        musica -> "$ALMACENAMIENTO/Music"
        plataforma == 0 -> "$ALMACENAMIENTO/Movies/Yt-dlp"
        else -> carpeta.trim()
    }

    private fun carpetaSubtitulos() = File(herramientas.temporal(), "subtitulos")
    private fun carpetaMiniaturas() = File(herramientas.temporal(), if (musica) "miniaturas-musica" else "miniaturas-videos")

    // Copias de las miniaturas para la lista (las de carpetaMiniaturas() se borran en cada descarga). En la carpeta de
    // datos, como el historial: la caché Android la puede vaciar cuando quiere
    private fun carpetaMiniaturasLista() = File(herramientas.datos, if (musica) "miniaturas-musica" else "miniaturas-videos")

    private fun nombreMiniatura(): String {
        carpetaMiniaturasLista().mkdirs()
        return File(carpetaMiniaturasLista(), "${System.currentTimeMillis()}-${++miniaturasGuardadas}").path
    }

    private fun archivoHistorial() = File(herramientas.datos, if (musica) "historial-musica.json" else "historial-videos.json")
    private fun archivoRutas() = File(herramientas.temporal(), if (musica) "rutas-musica.txt" else "rutas-videos.txt")

    // Lo de otras veces: sin lo que ya no está en el celular, y terminando de borrar lo que esperaba el «Deshacer»
    private fun cargarHistorial() {
        val archivo = archivoHistorial()
        if (!archivo.isFile) return
        val h = HistorialDescargas.cargar(runCatching { archivo.readText() }.getOrDefault(""))
        urlsFallidas = h.fallidas
        this["cantidadFallidas"] = urlsFallidas.size
        // Sin acceso a los archivos todo parecería borrado: la lista queda como estaba (y lo de la papelera, para
        // borrarlo otra vez que se pueda)
        if (!Plataforma.tieneAccesoArchivos()) {
            papeleraPendiente = h.papelera
            descargados.cargar(h.entradas)
            return
        }
        for (escondida in h.papelera) {
            File(escondida).delete()
            File(escondida).parentFile?.delete()     // solo si quedó vacía
        }
        val vivas = h.entradas.filter { File(it.ruta).exists() }
        val miniaturas = vivas.filter { it.miniatura.isNotEmpty() }.map { File(it.miniatura).name }.toSet()
        // Las miniaturas que ya no usa nadie
        carpetaMiniaturasLista().listFiles()?.filter { it.isFile && it.name !in miniaturas }?.forEach { it.delete() }
        descargados.cargar(vivas)
    }

    private fun guardarHistorial() {
        val h = HistorialDescargas.Historial(descargados.entradas, urlsFallidas, papeleraPendiente + borrados.map { it.escondida })
        runCatching {
            val tmp = File(archivoHistorial().path + ".tmp")
            tmp.writeText(HistorialDescargas.guardar(h))
            if (!tmp.renameTo(archivoHistorial())) tmp.delete()
        }
    }

    private fun anotarFallida(url: String) {
        val u = url.trim()
        if (u.isNotEmpty() && u !in fallidasNuevas) fallidasNuevas += u
    }

    /** Vuelve a bajar las URL que fallaron la última vez. */
    fun reintentar() {
        if (ocupada || urlsFallidas.isEmpty()) return
        this["urls"] = urlsFallidas.joinToString("\n")
        descargar()
    }

    fun olvidarFallidas() {
        urlsFallidas = emptyList()
        this["cantidadFallidas"] = 0
        guardarHistorial()
    }

    /** Saca todo de la lista (no borra los archivos). */
    fun vaciarHistorial() {
        confirmarBorrados()
        descargados.cargar(emptyList())
        carpetaMiniaturasLista().deleteRecursively()
    }

    private fun ponerOcupada(valor: Boolean) {
        if (ocupada == valor) return
        this["ocupada"] = valor
        alCambiarOcupada?.invoke()
    }

    private fun ponerEstado(texto: String, tipo: Int = INFO) {
        this["estado"] = texto
        this["tipoEstado"] = tipo
        alCambiarProgreso?.invoke()
    }

    private fun ponerProgreso(archivo: Int, hechas: Int) {
        this["progresoArchivo"] = archivo
        this["hechas"] = hechas
        alCambiarProgreso?.invoke()
    }

    private fun publicarAvisos() {
        this["avisos"] = avisos.joinToString("\n")
        this["cantidadAvisos"] = avisos.size
    }

    private fun anotar(texto: String) {
        avisos += texto
        publicarAvisos()
    }

    fun limpiarAvisos() {
        avisos.clear()
        publicarAvisos()
    }

    /** Agrega lo del portapapeles (lo lee la interfaz) a las URL. */
    fun pegarTexto(pegado: String) {
        val t = pegado.trim()
        if (t.isEmpty()) return
        var u = urls
        if (u.isNotBlank() && !u.endsWith('\n')) u += '\n'
        this["urls"] = u + t
    }

    fun descargar() {
        if (ocupada) return
        val lista = urls.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (lista.isEmpty()) { ponerEstado("No se ingresó ninguna URL.", ERROR); return }
        if (!Plataforma.tieneAccesoArchivos()) { ponerEstado("Falta dar acceso a los archivos (botón en la portada).", ERROR); return }
        if (destino().isEmpty()) { ponerEstado("Elegí una carpeta de destino.", ERROR); return }
        val carpetaDestino = File(destino())
        if (!carpetaDestino.isDirectory && !carpetaDestino.mkdirs()) { ponerEstado("No se pudo crear la carpeta ${destino()}.", ERROR); return }
        carpetaMiniaturas().deleteRecursively()
        carpetaSubtitulos().deleteRecursively()
        carpetaMiniaturas().mkdirs()

        cola = lista.toMutableList()
        urlsPedidas = lista
        eleccion = Eleccion()
        oferta.limpiar()
        this["total"] = lista.size
        indice = 0; listas = 0; fallidas = 0
        fallidasNuevas.clear()
        cancelado = false
        avisos.clear()
        publicarAvisos()
        this["mostrarProgreso"] = true
        ponerProgreso(0, 0)
        ponerOcupada(true)

        remoto = usarServidor
        if (remoto) {
            remotoEmpezar()
            return
        }
        // YouTube cambia seguido y un yt-dlp viejo deja de funcionar
        if (herramientas.ytDlpDesactualizado()) {
            actualizando = true
            ponerProgreso(-1, 0)
            ponerEstado("Buscando actualizaciones de yt-dlp…")
            iniciarYtDlp(listOf(herramientas.argumentosYtDlp().first(), "--update"))
            return
        }
        empezar()
    }

    private fun iniciarYtDlp(argumentos: List<String>, consulta: Boolean = false) {
        // La respuesta de la consulta es JSON por la salida estándar: los avisos van aparte
        proceso.unirSalidas = !consulta
        proceso.juntarSalida = consulta
        proceso.iniciar(herramientas.python(), argumentos, herramientas.ambiente())
    }

    // Después de actualizar yt-dlp: en videos, si se pidió, primero la consulta; si no, a descargar
    private fun empezar() {
        actualizando = false
        if (!musica && elegirPistas && !cancelado) {
            consultando = true
            indice = 0
            siguienteConsulta()
            return
        }
        siguienteUrl()
    }

    // «yt-dlp -J» de la URL siguiente (lo que hace Descargar.sh --pistas en Linux)
    private fun siguienteConsulta() {
        if (cancelado) {
            consultando = false
            finalizar()
            return
        }
        val url = urlsPedidas.getOrElse(indice) { "" }
        indice++
        ponerProgreso(-1, indice - 1)
        ponerEstado("Buscando calidades, subtítulos y pistas de audio (URL $indice de $total)…")
        iniciarYtDlp(herramientas.argumentosYtDlp() + argumentosConsulta() + listOf("--", url), consulta = true)
    }

    private fun terminoConsulta(codigo: Int, porSenal: Boolean) {
        val respuesta = proceso.salida.toString(Charsets.UTF_8)
        val errores = proceso.errores
        if (!cancelado && (codigo != 0 || porSenal || !oferta.agregar(respuesta))) {
            val mensaje = Regex("^ERROR: (.*)$", RegexOption.MULTILINE).findAll(errores).lastOrNull()?.groupValues?.get(1)?.trim() ?: ""
            val url = urlsPedidas.getOrElse(indice - 1) { "" }
            anotar("× No se pudo consultar $url: " + mensaje.ifEmpty { "yt-dlp terminó con código $codigo" })
            anotarFallida(url)
            fallidas++
        }
        if (indice < total && !cancelado) {
            siguienteConsulta()
            return
        }
        consultando = false
        indice = 0
        if (cancelado || fallidas == total) {
            // Si no se pudo consultar ninguna URL, tampoco se van a poder descargar
            cola.clear()
            finalizar()
            return
        }
        fallidas = 0
        fallidasNuevas.clear()    // las que no se pudieron consultar igual se intentan bajar
        // Aunque el sitio no informe calidades ni pistas, se pregunta igual: el formato siempre se puede elegir
        pedirEleccion()
    }

    private fun pedirEleccion() {
        ponerEstado("Elegí el formato, la calidad y qué subtítulos y pistas de audio incluir.")
        pistas.cargar(oferta)
        esperandoEleccion = true
        emitir("pedirEleccion")
    }

    /** La página de elección respondió (los idiomas, en el orden de la lista). */
    fun continuarConEleccion(elegido: Eleccion) {
        if (!esperandoEleccion) return
        esperandoEleccion = false
        eleccion = elegido
        if (remoto) remotoCrearTrabajo() else siguienteUrl()
    }

    fun cancelarEleccion() {
        if (!esperandoEleccion) return
        esperandoEleccion = false
        cancelado = true
        cola.clear()
        finalizar()
    }

    private fun siguienteUrl() {
        actualizando = false
        if (cola.isEmpty() || cancelado) {
            finalizar()
            return
        }
        val url = cola.removeAt(0)
        indice++
        mensajeError = ""
        ultimoPorcentaje = ""
        archivoRutas().delete()
        ponerProgreso(0, indice - 1)
        ponerEstado("URL $indice de $total: $url")

        // Las opciones de Logica/Descargar.sh
        val argumentos = herramientas.argumentosYtDlp().toMutableList()
        argumentos += listOf(
            "--write-thumbnail",
            "--convert-thumbnails", "jpg",      // la lista solo sabe mostrar jpg
            "--audio-quality", "0",
            "--embed-metadata",
            "--embed-thumbnail",
            "--prefer-free-formats",
            "--no-mtime",                       // la fecha del archivo es la de la descarga: sale primero en la galería
            "-o", "%(artist,uploader)s/%(title)s.%(ext)s",
            "-o", "thumbnail:${carpetaMiniaturas().path}/%(id)s.%(ext)s",
            "--print-to-file", "after_move:filepath", archivoRutas().path,
            "--newline",
            "--progress",
            "-P", destino(),
        )
        if (musica) {
            argumentos += "-x"
            if (!playlist) argumentos += "--no-playlist"
        } else {
            // El formato elegido (MKV si no); calidad, códecs, pistas y subtítulos si se eligieron
            argumentos += argumentosEleccion(eleccion, carpetaSubtitulos().path)
        }
        argumentos += listOf("--", url)
        iniciarYtDlp(argumentos)
    }

    fun cancelar() {
        if (!ocupada) return
        if (esperandoEleccion) {
            cancelarEleccion()
            return
        }
        cancelado = true
        cola.clear()
        ponerEstado("Cancelando…")
        if (remoto) {
            remotoCancelar()
            return
        }
        proceso.terminar()
    }

    private val PORCENTAJE = Regex("([0-9]+)(\\.[0-9]+)?%")
    private val PREFIJO_DESTINO = "[download] Destination: "

    private fun procesarLinea(linea: String) {
        when {
            actualizando -> if (linea.isNotEmpty()) anotar(linea)
            linea.startsWith(PREFIJO_DESTINO) -> {
                archivoActual = File(linea.substring(PREFIJO_DESTINO.length)).name
                ultimoPorcentaje = ""
                ponerProgreso(0, hechas)
                ponerEstado("Descargando $archivoActual")
            }
            linea.startsWith("[download]") -> {
                val m = PORCENTAJE.find(linea)
                if (m != null && m.groupValues[1] != ultimoPorcentaje) {
                    ultimoPorcentaje = m.groupValues[1]
                    val p = ultimoPorcentaje.toIntOrNull() ?: 0
                    ponerProgreso(p, hechas)
                    if (p >= 100) ponerEstado("Procesando $archivoActual (metadatos y carátula)…")
                }
            }
            linea.startsWith("ERROR: ") -> mensajeError = linea.substring(7)
            linea.startsWith("WARNING: ") -> anotar(linea)
        }
    }

    private fun ultimaMiniatura(): String =
        carpetaMiniaturas().listFiles { f -> f.isFile && (f.name.endsWith(".jpg") || f.name.endsWith(".png")) }
            ?.maxByOrNull { it.lastModified() }?.path ?: ""

    // Lo que se llegó a bajar se muestra aunque después algo haya fallado (playlists)
    private fun registrarTerminados(miniatura: String) {
        val archivo = archivoRutas()
        if (!archivo.isFile) return
        // Copia de la miniatura para la lista (la original se borra en la descarga siguiente)
        var copia = ""
        if (miniatura.isNotEmpty()) {
            copia = nombreMiniatura() + "." + File(miniatura).extension
            if (runCatching { File(miniatura).copyTo(File(copia)) }.isFailure) copia = ""
        }
        val rutas = runCatching { archivo.readText() }.getOrDefault("").split('\n').filter { it.isNotEmpty() }
        for (ruta in rutas) {
            val info = File(ruta)
            val nombre = if (musica) info.parentFile?.name + " — " + info.nameWithoutExtension else info.nameWithoutExtension
            descargados.agregar(nombre, ruta, copia)
            Plataforma.avisarArchivoNuevo(ruta)
            listas++
        }
    }

    private fun terminoProceso(codigo: Int, porSenal: Boolean) {
        if (consultando) {
            terminoConsulta(codigo, porSenal)
            return
        }
        if (actualizando) {
            // Si no se pudo actualizar se sigue con la versión que hay
            if (codigo == 0) herramientas.marcarYtDlpActualizado()
            else if (!cancelado) anotar("No se pudo actualizar yt-dlp; se usa la versión instalada.")
            empezar()
            return
        }
        val antes = listas
        registrarTerminados(ultimaMiniatura())
        if (!cancelado && (codigo != 0 || porSenal || listas == antes)) {
            fallidas++
            anotarFallida(urlsPedidas.getOrElse(indice - 1) { "" })
            anotar("× Falló: " + if (mensajeError.isEmpty()) "yt-dlp terminó con código $codigo"
                else explicarFallo(mensajeError, if (musica) "" else eleccion.contenedor))
            if (musica)
                anotar("   Puede deberse a la falta de cookies (probá con «Bajar con el servidor», que usa las del servidor).")
        }
        ponerProgreso(progresoArchivo, indice)
        siguienteUrl()
    }

    private fun finalizar() {
        urlsFallidas = if (cancelado) {
            // Lo cancelado no se llegó a intentar: las que fallaban de antes siguen para «Reintentar»
            urlsFallidas + fallidasNuevas.filter { it !in urlsFallidas }
        } else {
            fallidasNuevas.toList()
        }
        this["cantidadFallidas"] = urlsFallidas.size
        guardarHistorial()
        ponerProgreso(-1, total)
        this["mostrarProgreso"] = false
        // El estado primero: Sistema lo usa para el aviso de fin apenas deja de estar ocupada
        when {
            cancelado -> ponerEstado("Descarga cancelada.")
            fallidas > 0 -> ponerEstado("Terminó con errores: $listas descargado(s), $fallidas URL(s) fallaron.", ERROR)
            listas == 1 -> ponerEstado(if (musica) "Listo: 1 canción descargada." else "Listo: 1 video descargado.", EXITO)
            else -> ponerEstado(if (musica) "Listo: $listas canciones descargadas." else "Listo: $listas videos descargados.", EXITO)
        }
        ponerOcupada(false)
    }

    /**
     * Borrar con «Deshacer»: el archivo se esconde (mismo lugar, otro nombre) y recién se borra con confirmarBorrado()
     * (cuando se va el aviso) o al cerrar la app; deshacerBorrado() lo vuelve a poner. Falso si no hay nada que deshacer.
     */
    fun borrar(fila: Int): Boolean {
        val ruta = descargados.ruta(fila)
        if (ruta.isEmpty()) return false
        val entrada = descargados.entradas[fila]
        if (!File(ruta).exists()) {      // ya no estaba: solo se saca de la lista
            descargados.quitar(fila)
            return false
        }
        // Se esconde en la misma carpeta (un rename: no copia nada aunque sea un video enorme)
        val escondida = HistorialDescargas.rutaEscondida(ruta)
        File(escondida).delete()
        if (!File(ruta).renameTo(File(escondida))) {
            anotar("No se pudo borrar: $ruta")
            return false
        }
        Plataforma.avisarArchivoNuevo(ruta)    // para que deje de aparecer en la galería
        borrados += Borrado(entrada, escondida, fila)
        descargados.quitar(fila)               // guarda el historial (con el escondido en la papelera)
        return true
    }

    fun deshacerBorrado(ruta: String) {
        val i = borrados.indexOfFirst { it.entrada.ruta == ruta }
        if (i < 0) return
        val b = borrados.removeAt(i)
        if (File(b.escondida).renameTo(File(ruta))) {
            Plataforma.avisarArchivoNuevo(ruta)
            descargados.insertar(b.fila, b.entrada)
        } else {
            anotar("No se pudo recuperar: $ruta")
            guardarHistorial()
        }
    }

    fun confirmarBorrado(ruta: String) {
        val i = borrados.indexOfFirst { it.entrada.ruta == ruta }
        if (i < 0) return
        val b = borrados.removeAt(i)
        File(b.escondida).delete()
        File(ruta).parentFile?.delete()    // la carpeta del artista, si quedó vacía
        // La miniatura se comparte entre los archivos de una misma descarga (una lista): solo si ya no la usa otro
        val usada = descargados.entradas.any { it.miniatura == b.entrada.miniatura } || borrados.any { it.entrada.miniatura == b.entrada.miniatura }
        if (b.entrada.miniatura.isNotEmpty() && !usada) File(b.entrada.miniatura).delete()
        guardarHistorial()
    }

    fun confirmarBorrados() {
        while (borrados.isNotEmpty()) confirmarBorrado(borrados.first().entrada.ruta)
    }

    // ── Con el servidor ──

    private fun urlServidor(ruta: String): String {
        // Cada parte del camino va codificada (los nombres traen espacios, tildes, «#»…), como QUrl::toPercentEncoding
        val camino = ruta.split('/').joinToString("/") { codificar(it) }
        return ConfigServidor.webPublica + (if (musica) "/descargar-musica/" else "/descargar-videos/") + camino
    }

    private fun codificar(parte: String) = URLEncoder.encode(parte, "UTF-8").replace("+", "%20").replace("*", "%2A").replace("%7E", "~")

    // El mensaje de error que manda el servidor ({"error": "..."}), o uno según el código
    private fun mensajeDe(codigo: Int, cuerpo: ByteArray): String {
        if (codigo == 0) return "No se pudo conectar con el servidor."
        val mensaje = runCatching { JSONObject(String(cuerpo, Charsets.UTF_8)).optString("error") }.getOrDefault("")
        return mensaje.ifEmpty { "El servidor respondió con el código $codigo." }
    }

    private fun megas(bytes: Long) = String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))

    private fun remotoEmpezar() {
        vueltaRemota++
        trabajoRemoto = ""
        estadoRemoto = ""
        ultimoRemoto = JSONObject()
        porBajar.clear()
        vistos.clear()
        trayendo = false
        fallosSeguidos = 0
        traidosFallidos = 0
        if (!musica && elegirPistas) {
            consultando = true
            indice = 0
            remotoSiguienteConsulta()
            return
        }
        remotoCrearTrabajo()
    }

    // La consulta de una URL la hace el servidor (con sus cookies): mismo paso que «yt-dlp -J» en el celular
    private fun remotoSiguienteConsulta() {
        val url = urlsPedidas.getOrElse(indice) { "" }
        indice++
        ponerProgreso(-1, indice - 1)
        ponerEstado("El servidor está buscando calidades, subtítulos y pistas de audio (URL $indice de $total)…")
        val vuelta = vueltaRemota
        Red.enviar(urlServidor("api/consulta"), JSONObject().put("url", url).toString(), 90) { codigo, cuerpo ->
            if (vuelta != vueltaRemota || !ocupada) return@enviar
            if (!cancelado && (codigo != 200 || !oferta.agregar(String(cuerpo, Charsets.UTF_8)))) {
                anotar("× No se pudo consultar $url: ${mensajeDe(codigo, cuerpo)}")
                anotarFallida(url)
                fallidas++
            }
            if (indice < total && !cancelado) {
                remotoSiguienteConsulta()
                return@enviar
            }
            consultando = false
            indice = 0
            if (cancelado || fallidas == total) {
                finalizar()
                return@enviar
            }
            fallidas = 0
            fallidasNuevas.clear()    // las que no se pudieron consultar igual se mandan a bajar
            pedirEleccion()           // siempre: el formato se puede elegir aunque no haya nada más
        }
    }

    private fun remotoCrearTrabajo() {
        val datos = JSONObject()
            .put("urls", JSONArray(urlsPedidas))
            // En el celular los videos bajan la playlist entera (no llevan --no-playlist)
            .put("playlist", if (musica) playlist else true)
        if (!musica) {
            datos.put("calidad", eleccion.calidad).put("vcodec", eleccion.vcodec).put("acodec", eleccion.acodec)
                .put("contenedor", eleccion.contenedor)     // un servidor sin actualizar lo ignora (MKV)
                .put("audios", JSONArray(eleccion.audios)).put("subtitulos", JSONArray(eleccion.subtitulos))
        }
        ponerProgreso(-1, 0)
        ponerEstado("Mandando los enlaces al servidor…")
        val vuelta = vueltaRemota
        Red.enviar(urlServidor("api/trabajos"), datos.toString()) { codigo, cuerpo ->
            val id = runCatching { JSONObject(String(cuerpo, Charsets.UTF_8)).optString("id") }.getOrDefault("")
            if (vuelta != vueltaRemota || !ocupada) {
                // Se canceló mientras tanto: que el servidor tampoco siga
                if (id.isNotEmpty()) Red.enviar(urlServidor("api/trabajos/$id/cancelar"), "") { _, _ -> }
                return@enviar
            }
            if (codigo != 201 || id.isEmpty()) {
                remotoFallo(mensajeDe(codigo, cuerpo))
                return@enviar
            }
            trabajoRemoto = id
            ponerEstado("En la cola del servidor…")
            remotoPreguntar()
        }
    }

    private fun remotoPreguntar() {
        if (trabajoRemoto.isEmpty() || terminado(estadoRemoto)) return
        val vuelta = vueltaRemota
        Red.pedir(urlServidor("api/trabajos/$trabajoRemoto")) { codigo, cuerpo ->
            if (vuelta != vueltaRemota || !ocupada || terminado(estadoRemoto)) return@pedir
            val documento = runCatching { JSONObject(String(cuerpo, Charsets.UTF_8)) }.getOrNull()
            if (codigo == 200 && documento != null) {
                fallosSeguidos = 0
                remotoProcesar(documento)
                return@pedir
            }
            if (codigo == 404) {
                remotoFallo("El servidor ya no tiene esta descarga (venció o se reinició).")
                return@pedir
            }
            // Un corte de la conexión del celular: se sigue intentando un rato (el servidor sigue bajando)
            if (++fallosSeguidos >= 40) {
                remotoFallo("Se perdió la conexión con el servidor.")
                return@pedir
            }
            temporizadorRemoto.empezar()
        }
    }

    private fun remotoProcesar(trabajo: JSONObject) {
        ultimoRemoto = trabajo
        val leido = TrabajoServidor.leer(trabajo)
        estadoRemoto = leido.estado

        // Archivos que terminaron en el servidor y todavía no se pidieron
        for (nuevo in leido.archivos) {
            val clave = nuevo.carpeta + "/" + nuevo.nombre
            if (vistos.add(clave)) porBajar += nuevo
        }
        val hechasUrls = leido.hechasUrls

        // Mientras se trae un archivo, la tarjeta muestra eso; si no, lo que hace el servidor
        if (trayendo) {
            ponerProgreso(progresoArchivo, hechasUrls)
        } else if (estadoRemoto == "en cola") {
            ponerProgreso(-1, hechasUrls)
            ponerEstado("En la cola del servidor (esperando turno)…")
        } else if (estadoRemoto == "descargando") {
            ponerProgreso(if (leido.actual.isEmpty()) -1 else leido.porcentaje, hechasUrls)
            var texto = when {
                leido.actual.isEmpty() -> "El servidor está preparando la descarga…"
                leido.porcentaje >= 100 -> "El servidor está procesando ${leido.actual}…"
                else -> "El servidor está bajando ${leido.actual}"
            }
            if (leido.item.isNotEmpty()) texto += " (${leido.item})"
            ponerEstado(texto)
        }

        remotoSiguienteArchivo()
        if (terminado(estadoRemoto)) remotoQuizasTerminar() else temporizadorRemoto.empezar()
    }

    // Trae al celular el siguiente archivo terminado (primero su miniatura, que es chica, para la lista)
    private fun remotoSiguienteArchivo() {
        if (trayendo || porBajar.isEmpty() || cancelado) return
        enCamino = porBajar.removeAt(0)
        trayendo = true
        val carpeta = File(destino(), nombreSeguro(enCamino.carpeta))
        if (!carpeta.isDirectory && !carpeta.mkdirs()) {
            anotar("× No se pudo crear la carpeta ${carpeta.path}.")
            traidosFallidos++
            trayendo = false
            remotoSiguienteArchivo()
            remotoQuizasTerminar()
            return
        }
        val final = File(carpeta, nombreSeguro(enCamino.nombre)).path
        rutaEnCamino = "$final.parcial"
        File(rutaEnCamino).delete()
        val base = "api/trabajos/$trabajoRemoto/"
        val vuelta = vueltaRemota

        fun traerArchivo(miniatura: String) {
            archivoActual = File(enCamino.nombre).nameWithoutExtension
            ponerProgreso(0, hechas)
            remotoMostrarTransferencia()
            temporizadorTransferencia.empezar()
            val archivo = enCamino
            Red.descargar(urlServidor(base + "archivos/${archivo.carpeta}/${archivo.nombre}"), rutaEnCamino) { codigo ->
                if (vuelta == vueltaRemota) remotoTerminoArchivo(codigo, archivo, final, miniatura)
            }
        }
        if (!enCamino.miniatura) {
            traerArchivo("")
            return
        }
        val miniatura = nombreMiniatura() + ".jpg"
        val miniaturaEnServidor = File(enCamino.nombre).nameWithoutExtension + ".jpg"
        Red.descargar(urlServidor(base + "miniaturas/${enCamino.carpeta}/$miniaturaEnServidor"), miniatura) { codigo ->
            if (vuelta != vueltaRemota) return@descargar
            if (cancelado) {
                trayendo = false
                remotoQuizasTerminar()
                return@descargar
            }
            if (codigo != 200) File(miniatura).delete()
            traerArchivo(if (codigo == 200) miniatura else "")
        }
    }

    private fun remotoMostrarTransferencia() {
        if (!trayendo || rutaEnCamino.isEmpty()) return
        val bajado = File(rutaEnCamino).length()
        val porcentaje = if (enCamino.tamano > 0) minOf(100L, bajado * 100 / enCamino.tamano).toInt() else -1
        ponerProgreso(porcentaje, hechas)
        ponerEstado("Trayendo al celular: $archivoActual (${megas(bajado)} de ${megas(enCamino.tamano)})")
    }

    private fun remotoTerminoArchivo(codigo: Int, archivo: TrabajoServidor.Archivo, final: String, miniatura: String) {
        temporizadorTransferencia.parar()
        trayendo = false
        if (codigo == 200) {
            File(final).delete()    // si ya estaba (otra descarga del mismo video), se reemplaza
            if (File(rutaEnCamino).renameTo(File(final))) {
                val info = File(final)
                val nombre = if (musica) info.parentFile?.name + " — " + info.nameWithoutExtension else info.nameWithoutExtension
                descargados.agregar(nombre, final, miniatura)
                Plataforma.avisarArchivoNuevo(final)
                listas++
            } else {
                anotar("× No se pudo guardar $final.")
                File(rutaEnCamino).delete()
                traidosFallidos++
            }
        } else {
            File(rutaEnCamino).delete()
            if (!cancelado) {
                anotar("× No se pudo traer «${archivo.nombre}» del servidor (${if (codigo != 0) "código $codigo" else "se cortó la conexión"}).")
                traidosFallidos++
            }
        }
        rutaEnCamino = ""
        remotoSiguienteArchivo()
        remotoQuizasTerminar()
    }

    // Termina cuando el servidor terminó y ya se trajo todo (o se canceló)
    private fun remotoQuizasTerminar() {
        if (!ocupada || trayendo || !terminado(estadoRemoto) || (porBajar.isNotEmpty() && !cancelado)) return
        temporizadorRemoto.parar()
        if (!cancelado) {
            val leido = TrabajoServidor.leer(ultimoRemoto)
            for (url in leido.fallidas) {
                fallidas++
                anotarFallida(url.url)
                anotar("× Falló ${url.url}: ${url.error}")
            }
            if (estadoRemoto == "perdido") {
                fallidas += maxOf(1, leido.sinTerminar)
                // Las que no llegaron a terminar (o todas, si el trabajo ni se creó) se pueden reintentar
                val urls = ultimoRemoto.optJSONArray("urls") ?: JSONArray()
                if (urls.length() == 0) urlsPedidas.forEach { anotarFallida(it) }
                for (i in 0 until urls.length()) {
                    val u = urls.optJSONObject(i) ?: continue
                    if (u.optString("estado") != "listo") anotarFallida(u.optString("url"))
                }
            }
            fallidas += traidosFallidos
        }
        vueltaRemota++    // lo que llegue tarde de esta descarga ya no cuenta
        finalizar()
    }

    private fun remotoFallo(mensaje: String) {
        if (!ocupada) return
        anotar("× $mensaje")
        estadoRemoto = "perdido"
        temporizadorRemoto.parar()
        porBajar.clear()
        if (trayendo) Red.cancelarDescarga(rutaEnCamino)    // su respuesta termina la descarga
        else remotoQuizasTerminar()
    }

    private fun remotoCancelar() {
        porBajar.clear()
        temporizadorRemoto.parar()
        if (trabajoRemoto.isNotEmpty() && !terminado(estadoRemoto))
            Red.enviar(urlServidor("api/trabajos/$trabajoRemoto/cancelar"), "") { _, _ -> }
        estadoRemoto = "cancelado"
        if (trayendo) {
            Red.cancelarDescarga(rutaEnCamino)    // su respuesta termina la descarga
            return
        }
        // Si quedaba una consulta o el pedido de crear el trabajo, sus respuestas se ignoran (vueltaRemota)
        consultando = false
        remotoQuizasTerminar()
    }
}
