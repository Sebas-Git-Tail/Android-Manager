// Lo que el respaldo y la restauración leen de la salida de rsync y los argumentos que arman.
//
// Respaldo con versiones (el mismo criterio en los tres Manager): la copia espejo sigue igual
// (Respaldos/<persona>/<celular>/, con --delete), pero lo que rsync borraría o pisaría en el servidor no se pierde:
// --backup lo mueve a la carpeta hermana <celular>.anteriores/<AAAA-MM-DD_HH-MM>/, que queda fuera de lo que limpia
// --delete. Las versiones de más de 30 días se borran en la misma conexión (--rsync-path).
package com.sebastian.androidmanager.nucleo

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

object AnalisisRsync {
    const val DIAS_ANTERIORES = 30

    // [0-9] y no \d: en Android (ICU) \d acepta también dígitos de otros alfabetos.
    // Anclada y con el tamaño adelante («13B», «2.00MB», «1,5G»), porque un archivo puede llamarse «99% seguro.txt»
    private val PROGRESO = Regex("^[0-9.,]+[kKMGTPE]?B?\\s+([0-9]+)%\\s")
    private val VERSION = Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}_[0-9]{2}-[0-9]{2}$")
    private val FORMATO_VERSION = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm")
    private val RUTA_SEGURA = Regex("^/[A-Za-z0-9/._-]+$")
    private val ENTRADA = Regex("^([dlcbps-])[rwxsStTl-]{9}\\s+[0-9,.]+\\s+[0-9]{4}/[0-9]{2}/[0-9]{2}\\s+[0-9]{2}:[0-9]{2}:[0-9]{2}\\s(.+)$")

    /** «2.00MB  99%  2.00GB/s 0:00:01 (xfr#1, to-chk=0/3)» → 99; -1 si la línea no es de avance. */
    fun porcentaje(linea: String): Int = PROGRESO.find(linea)?.groupValues?.get(1)?.toIntOrNull() ?: -1

    /** «backed up DCIM/foto.jpg to ../x.anteriores/…» (--info=backup1): un archivo que pasó a «anteriores». */
    fun esPasoAAnteriores(linea: String) = linea.startsWith("backed up ")

    /** Encabezados y estadísticas de rsync, que no son nombres de archivo. */
    fun esEncabezado(linea: String) = linea == "sending incremental file list" || linea == "receiving incremental file list" ||
        linea.startsWith("sent ") || linea.startsWith("total size") || linea == "./"

    fun carpetaAnteriores(celular: String) = "$celular.anteriores"
    fun nombreVersion(cuando: LocalDateTime): String = cuando.format(FORMATO_VERSION)
    fun esNombreVersion(nombre: String) = VERSION.matches(nombre)

    /** «26/11/2026 10:05» para mostrar una versión («» si el nombre no es de una). */
    fun textoVersion(nombre: String): String {
        if (!esNombreVersion(nombre)) return ""
        val cuando = runCatching { LocalDateTime.parse(nombre, FORMATO_VERSION) }.getOrNull() ?: return ""
        return cuando.format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
    }

    /** --backup-dir, relativo a la carpeta de destino: «--backup-dir=../<celular>.anteriores/<fecha>». */
    fun argumentoBackupDir(celular: String, cuando: LocalDateTime) = "--backup-dir=../${carpetaAnteriores(celular)}/${nombreVersion(cuando)}"

    /**
     * --rsync-path que, antes del rsync del servidor, borra las versiones de más de «dias» días de todas las carpetas
     * *.anteriores de la persona. Va entre comillas simples y anda igual en bash y en fish (el shell del servidor).
     * Vacío si la ruta tiene caracteres que no conviene meter en un comando: entonces el respaldo se hace igual, sin
     * limpiar.
     */
    fun rsyncPathConLimpieza(carpetaPersona: String, dias: Int = DIAS_ANTERIORES): String {
        var carpeta = carpetaPersona
        while (carpeta.length > 1 && carpeta.endsWith('/')) carpeta = carpeta.dropLast(1)
        if (!RUTA_SEGURA.matches(carpeta) || ".." in carpeta || dias < 1) return ""
        // Profundidad 2 desde la persona: <persona>/<algo>.anteriores/<versión>. La fecha que cuenta es la de la
        // carpeta de la versión (los archivos de adentro conservan la suya, que puede ser vieja)
        return "find '$carpeta' -mindepth 2 -maxdepth 2 -type d -path '*.anteriores/*' -mtime +$dias -exec rm -rf '{}' + 2>/dev/null; rsync"
    }

    /** Un nombre literal dentro de un patrón de --include/--exclude (escapa * ? [ y \). */
    fun escaparPatron(nombre: String) = buildString {
        for (c in nombre) {
            if (c == '*' || c == '?' || c == '[' || c == '\\') append('\\')
            append(c)
        }
    }

    /**
     * Los --include/--exclude para listar (rsync --list-only -r) desde la carpeta de la persona solo lo que hace falta
     * para restaurar: las carpetas de primer nivel del respaldo, las versiones y sus carpetas.
     */
    fun filtrosListado(celular: String): List<String> {
        val c = escaparPatron(celular)
        val a = escaparPatron(carpetaAnteriores(celular))
        return listOf("--include=/$c/", "--include=/$c/*/", "--include=/$a/", "--include=/$a/*/", "--include=/$a/*/*/", "--exclude=*")
    }

    /** Una línea de --list-only: «drwxr-xr-x          4,096 2026/11/26 10:00:00 celular/DCIM». */
    data class EntradaListado(val carpeta: Boolean, val ruta: String)

    fun entradaListado(linea: String): EntradaListado? {
        val m = ENTRADA.find(linea) ?: return null
        return EntradaListado(m.groupValues[1] == "d", m.groupValues[2].removeSuffix("/"))
    }

    /** Qué se puede restaurar: las carpetas del respaldo actual, las versiones (la más nueva primero) y sus carpetas. */
    data class OpcionesRestauracion(
        val hayRespaldo: Boolean = false,
        val carpetasActual: List<String> = emptyList(),
        val versiones: List<String> = emptyList(),
        val carpetasVersion: Map<String, List<String>> = emptyMap(),
    )

    fun opcionesRestauracion(lineas: List<String>, celular: String): OpcionesRestauracion {
        var hay = false
        val actual = mutableListOf<String>()
        val versiones = mutableListOf<String>()
        val porVersion = LinkedHashMap<String, MutableList<String>>()
        val prefijoActual = "$celular/"
        val prefijoAnteriores = carpetaAnteriores(celular) + "/"
        for (linea in lineas) {
            val e = entradaListado(linea) ?: continue
            if (!e.carpeta) continue
            when {
                e.ruta == celular -> hay = true
                e.ruta.startsWith(prefijoActual) -> {
                    val resto = e.ruta.substring(prefijoActual.length)
                    if (resto.isNotEmpty() && '/' !in resto) actual += resto
                }
                e.ruta.startsWith(prefijoAnteriores) -> {
                    val partes = e.ruta.substring(prefijoAnteriores.length).split('/')
                    if (!esNombreVersion(partes[0])) continue
                    if (partes[0] !in versiones) versiones += partes[0]
                    if (partes.size == 2 && partes[1].isNotEmpty())
                        porVersion.getOrPut(partes[0]) { mutableListOf() } += partes[1]
                }
            }
        }
        return OpcionesRestauracion(hay, actual.sortedWith(String.CASE_INSENSITIVE_ORDER),
            versiones.sortedDescending(),     // AAAA-MM-DD: la más nueva primero
            porVersion.mapValues { it.value.sortedWith(String.CASE_INSENSITIVE_ORDER) })
    }
}

/**
 * Lee la salida de rsync en una simulación (--dry-run --itemize-changes --stats) y cuenta qué se copiaría y qué se
 * borraría del respaldo, para poder revisarlo antes de la copia real.
 */
class ResumenSimulacion {
    var archivosACopiar = 0; private set
    var archivosABorrar = 0; private set
    var tamanoACopiar = ""; private set           // como lo escribe rsync: 1.23G
    val primerosABorrar = mutableListOf<String>()
    var borradosOmitidos = false; private set     // rsync no llegó a evaluar los borrados

    /** Verdadero si la línea era parte del resumen (no hay que mostrarla de otra forma). */
    fun procesar(linea: String): Boolean {
        BORRADO.find(linea)?.let {
            val ruta = it.groupValues[1]
            if (!ruta.endsWith('/')) {    // las carpetas no cuentan: sus archivos ya aparecen uno por uno
                archivosABorrar++
                if (primerosABorrar.size < MAXIMO_EN_LISTA) primerosABorrar += ruta
            }
            return true
        }
        CAMBIO.find(linea)?.let {
            // <f o >f: el contenido se copiaría. El resto son carpetas o cambios de fecha y permisos.
            if (it.groupValues[2] == "f" && (it.groupValues[1] == "<" || it.groupValues[1] == ">")) archivosACopiar++
            return true
        }
        TOTAL.find(linea)?.let {
            tamanoACopiar = it.groupValues[1]
            return true
        }
        if ("skipping file deletion" in linea) borradosOmitidos = true    // esta línea también se muestra como aviso
        return false
    }

    companion object {
        // Puede haber decenas de miles: se cuentan todos, pero se listan solo estos
        private const val MAXIMO_EN_LISTA = 200
        private val BORRADO = Regex("^\\*deleting\\s+(.+)$")
        // <f+++++++++ ruta: tipo de cambio, tipo de archivo y 9 atributos
        private val CAMBIO = Regex("^([<>ch.])([fdLDS])\\S{9} (.+)$")
        private val TOTAL = Regex("^Total transferred file size: (\\S+) bytes$")
    }
}
