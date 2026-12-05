// Las herramientas que trae la app: Python con yt-dlp y ffmpeg (para Videos y Música), rsync y el cliente SSH de
// Dropbear (para Respaldo, Servidor y Minecraft). Los programas van como bibliotecas nativas (lib*.so, Android las deja
// ejecutables en la carpeta de bibliotecas) y el resto (Python, yt-dlp, las bibliotecas de ffmpeg) en assets/entorno.tgz,
// que se descomprime en files/entorno la primera vez después de instalar o actualizar.
//
// Propiedades: listas, preparando, error, versionYtDlp.
package com.sebastian.androidmanager.logica

import android.content.Context
import android.system.Os
import com.sebastian.androidmanager.base.Ajustes
import com.sebastian.androidmanager.base.Objeto
import com.sebastian.androidmanager.base.Proceso
import com.sebastian.androidmanager.base.aparte
import java.io.File

class Herramientas(private val contexto: Context) : Objeto("Herramientas") {
    /** files/: el entorno, los ajustes viejos, la marca de yt-dlp, el historial de descargas. */
    val datos: File = contexto.filesDir
    private val bibliotecas = File(contexto.applicationInfo.nativeLibraryDir)
    val entorno = File(datos, "entorno")
    private val marca = File(entorno, ".firma")
    private val marcaYtDlp = File(datos, ".yt-dlp-actualizado")
    private val bin = File(datos, "bin")

    init {
        this["listas"] = false
        this["preparando"] = false
        this["error"] = ""
        this["versionYtDlp"] = ""
    }

    val listas get() = bool("listas")

    /** La caché de la app (TMPDIR de yt-dlp, miniaturas y subtítulos de la descarga en curso). */
    fun temporal(): File = contexto.cacheDir.also { it.mkdirs() }

    private fun biblioteca(nombre: String) = File(bibliotecas, nombre).path
    fun python() = biblioteca("libpython.so")
    fun rsync() = biblioteca("librsync.so")
    fun dbclient() = biblioteca("libdbclient.so")
    fun dropbearkey() = biblioteca("libdropbearkey.so")
    fun respaldoDisponible() = File(rsync()).exists() && File(dbclient()).exists()

    /** Las variables con las que corren Python, ffmpeg, rsync y dbclient (HOME es files/: ahí quedan .ssh y las claves). */
    fun ambiente(): Map<String, String> {
        val usrPython = File(entorno, "python/usr").path
        return HashMap(System.getenv()).apply {
            put("HOME", datos.path)
            put("TMPDIR", temporal().path)
            put("PATH", bin.path + ":/system/bin")
            put("LD_LIBRARY_PATH", listOf("$usrPython/lib", File(entorno, "ffmpeg/usr/lib").path, bibliotecas.path).joinToString(":"))
            put("PYTHONHOME", usrPython)
            put("PYTHONUNBUFFERED", "1")    // el avance llega al momento
            put("PYTHONUTF8", "1")
            put("SSL_CERT_FILE", "$usrPython/etc/tls/cert.pem")
        }
    }

    /** Lo que va antes de las opciones de cada descarga: el script de yt-dlp, dónde está ffmpeg, QuickJS y la caché. */
    fun argumentosYtDlp(): List<String> = listOf(
        File(entorno, "yt-dlp").path,
        "--ffmpeg-location", bin.path,
        "--js-runtimes", "quickjs:" + biblioteca("libqjs.so"),
        "--cache-dir", File(temporal(), "yt-dlp").path,
    )

    /** YouTube cambia seguido y un yt-dlp viejo deja de funcionar: se actualiza una vez por día. */
    fun ytDlpDesactualizado() = !marcaYtDlp.exists() || System.currentTimeMillis() - marcaYtDlp.lastModified() > 24 * 60 * 60 * 1000L

    fun marcarYtDlpActualizado() {
        runCatching { marcaYtDlp.writeText(java.time.LocalDateTime.now().toString()) }
        consultarVersionYtDlp()
    }

    /** Al abrir la app: los enlaces de ffmpeg y, si cambió el entorno del APK, descomprimirlo. */
    fun preparar() {
        this["preparando"] = true
        this["error"] = ""
        crearEnlaces()
        val firma = firmaTar()
        if (firma.isNotEmpty() && leer(marca) == firma) {
            terminarPreparacion(null)
            return
        }
        if (firma.isEmpty()) {
            terminarPreparacion("Falta entorno.tgz en la app.")
            return
        }
        aparte("preparar", { descomprimir(firma) }) { terminarPreparacion(it) }
    }

    private fun terminarPreparacion(error: String?) {
        this["preparando"] = false
        this["error"] = error ?: ""
        this["listas"] = error == null
        if (error == null) consultarVersionYtDlp()
    }

    // Identifica la versión del entorno incluido en la app (su sha256, que anota Preparar-binarios.sh): si cambia, hay
    // que descomprimirlo de nuevo
    private fun firmaTar(): String = runCatching { contexto.assets.open("entorno.firma").use { it.readBytes().toString(Charsets.UTF_8).trim() } }
        .getOrDefault("")

    private fun leer(f: File) = runCatching { f.readText().trim() }.getOrDefault("")

    /** En un hilo aparte. null si salió bien; si no, el mensaje de error. */
    private fun descomprimir(firma: String): String? {
        // Se descomprime en otra carpeta: si se corta a la mitad, no queda un entorno roto
        val destino = File(datos, "entorno.nuevo")
        destino.deleteRecursively()
        destino.mkdirs()
        val salida = StringBuilder()
        val codigo = try {
            // «-f -»: lo lee de la entrada estándar, de a pedazos (sin cargarlo entero en memoria)
            val tar = ProcessBuilder("/system/bin/tar", "xzf", "-", "-C", destino.path).redirectErrorStream(true).start()
            val lector = Thread { runCatching { salida.append(tar.inputStream.bufferedReader().readText()) } }.apply { start() }
            runCatching {
                contexto.assets.open("entorno.tgz").use { entrada -> tar.outputStream.use { entrada.copyTo(it, 1 shl 20) } }
            }
            val c = tar.waitFor()
            lector.join()
            c
        } catch (e: Exception) {
            destino.deleteRecursively()
            return "No se pudo ejecutar tar."
        }
        if (codigo != 0) {
            destino.deleteRecursively()
            return "No se pudo preparar la app: " + salida.toString().trim()
        }
        entorno.deleteRecursively()
        if (!destino.renameTo(entorno)) return "No se pudo preparar la app."
        runCatching { marca.writeText(firma) }
        return null
    }

    // yt-dlp busca ffmpeg y ffprobe por su nombre. La carpeta de bibliotecas cambia con cada instalación, así que los
    // enlaces se rehacen cada vez que se abre la app.
    private fun crearEnlaces() {
        bin.mkdirs()
        for (programa in listOf("ffmpeg", "ffprobe")) {
            val enlace = File(bin, programa)
            enlace.delete()
            runCatching { Os.symlink(biblioteca("lib$programa.so"), enlace.path) }
        }
    }

    // «yt-dlp --version», aparte y solo si el archivo cambió (Python tarda en arrancar): se recuerda junto con la fecha
    // de yt-dlp
    private val consulta = Proceso("yt-dlp-version").apply { unirSalidas = false }

    private fun consultarVersionYtDlp() {
        val ytDlp = File(entorno, "yt-dlp")
        val huella = "${ytDlp.lastModified()}-${ytDlp.length()}"
        if (Ajustes.texto(Ajustes.YTDLP_HUELLA) == huella) {
            this["versionYtDlp"] = Ajustes.texto(Ajustes.YTDLP_VERSION)
            return
        }
        if (consulta.corriendo) return
        val renglones = mutableListOf<String>()
        consulta.alRenglon = { renglones += it }
        consulta.alTerminar = { codigo, _ ->
            val version = renglones.lastOrNull { it.isNotBlank() }?.trim() ?: ""
            if (codigo == 0 && version.isNotEmpty() && version.length <= 40) {
                this["versionYtDlp"] = version
                Ajustes.poner(Ajustes.YTDLP_HUELLA, huella)
                Ajustes.poner(Ajustes.YTDLP_VERSION, version)
            }
        }
        consulta.iniciar(python(), listOf(ytDlp.path, "--version"), ambiente())
    }
}
