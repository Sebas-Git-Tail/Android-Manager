// Un programa externo (yt-dlp con Python, rsync, dbclient, dropbearkey), como QProcess en la versión Qt: la salida
// llega por renglones al hilo principal y al terminar avisa con el código de salida.
//
// Corre en su propio grupo de procesos (setsid), así «Cancelar» corta también lo que haya lanzado (el ffmpeg de
// yt-dlp, el dbclient de rsync): se le manda la señal al grupo entero. Para saber el número del grupo, un sh
// intermedio escribe «PID:<n>» antes de convertirse en el programa (exec): después de setsid ese número es el del
// grupo, y la salida de verdad empieza en el renglón siguiente.
package com.sebastian.androidmanager.base

import android.os.Handler
import android.os.Looper
import android.system.Os
import android.system.OsConstants
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

val principal = Handler(Looper.getMainLooper())

/** Corre [accion] en el hilo principal (como una señal de Qt entre hilos). */
fun enPrincipal(accion: () -> Unit) {
    principal.post(accion)
}

/** Corre [trabajo] en un hilo aparte y su resultado vuelve al hilo principal. */
fun <T> aparte(nombre: String = "trabajo", trabajo: () -> T, alTerminar: (T) -> Unit) {
    Thread({
        val r = trabajo()
        enPrincipal { alTerminar(r) }
    }, nombre).start()
}

/** Como QTimer: en el hilo principal, de una vez o repetido. */
class Temporizador(var intervaloMs: Long, private val repetir: Boolean = false, private val accion: () -> Unit) {
    private val tarea = object : Runnable {
        override fun run() {
            if (repetir) principal.postDelayed(this, intervaloMs) else activo = false
            accion()
        }
    }
    var activo = false
        private set

    fun empezar(ms: Long = intervaloMs) {
        intervaloMs = ms
        principal.removeCallbacks(tarea)
        activo = true
        principal.postDelayed(tarea, ms)
    }

    fun parar() {
        principal.removeCallbacks(tarea)
        activo = false
    }
}

/** Espera [ms] y corre [accion] en el hilo principal (QTimer::singleShot). */
fun despues(ms: Long, accion: () -> Unit) {
    principal.postDelayed(accion, ms)
}

class Proceso(private val etiqueta: String) {
    /** Cada renglón de la salida (con las dos salidas juntas, o solo la estándar si [unirSalidas] es falso). */
    var alRenglon: ((String) -> Unit)? = null
    /** Al terminar: código de salida y si lo cortó una señal (Cancelar o cerrar la app). */
    var alTerminar: ((codigo: Int, porSenal: Boolean) -> Unit)? = null
    /** Si no se pudo ejecutar (el programa no está, sin permiso…). */
    var alFallarInicio: ((String) -> Unit)? = null

    /** Falso: la salida de errores va aparte, entera en [errores] al terminar. */
    var unirSalidas = true
    /** rsync separa las actualizaciones de progreso con \r. */
    var cortarEnRetorno = false
    /** No avisa renglón por renglón: la salida estándar queda entera en [salida] al terminar (la consulta de yt-dlp). */
    var juntarSalida = false

    var salida: ByteArray = ByteArray(0); private set
    var errores: String = ""; private set

    @Volatile private var proceso: Process? = null
    @Volatile private var grupo = 0
    private var vuelta = 0

    val corriendo get() = proceso != null

    /**
     * Empieza el programa. Falso (y avisa con [alFallarInicio]) si no se pudo. [entrada], si viene, se le escribe por la
     * entrada estándar (el pedido de alta de la clave de respaldo); si no, la entrada se cierra enseguida.
     */
    fun iniciar(programa: String, argumentos: List<String>, ambiente: Map<String, String>, carpeta: File? = null,
                entrada: ByteArray? = null): Boolean {
        if (proceso != null) return false
        val estaVuelta = ++vuelta
        salida = ByteArray(0)
        errores = ""
        grupo = 0
        if (!File(programa).exists()) {
            enPrincipal { if (estaVuelta == vuelta) alFallarInicio?.invoke("no está $programa") }
            return false
        }
        val comando = listOf("/system/bin/setsid", "-w", "/system/bin/sh", "-c", "echo PID:$$; exec \"$@\"", "sh", programa) + argumentos
        val p = try {
            ProcessBuilder(comando).apply {
                environment().clear()
                environment().putAll(ambiente)
                redirectErrorStream(unirSalidas)
                if (carpeta != null) directory(carpeta)
            }.start()
        } catch (e: Exception) {
            val mensaje = e.message ?: e.toString()
            enPrincipal { if (estaVuelta == vuelta) alFallarInicio?.invoke(mensaje) }
            return false
        }
        proceso = p
        if (entrada == null) p.outputStream.close()
        else Thread({ runCatching { p.outputStream.use { it.write(entrada) } } }, "$etiqueta-entrada").start()
        val juntar = juntarSalida
        val enRetorno = cortarEnRetorno
        val lectorSalida = Thread({ leer(p.inputStream, estaVuelta, juntar, enRetorno) }, "$etiqueta-salida")
        val juntados = ByteArrayOutputStream()
        val lectorErrores = if (unirSalidas) null else Thread({
            runCatching { p.errorStream.use { it.copyTo(juntados) } }
        }, "$etiqueta-errores")
        lectorSalida.start()
        lectorErrores?.start()
        Thread({
            val codigo = runCatching { p.waitFor() }.getOrDefault(-1)
            lectorSalida.join()
            lectorErrores?.join()
            val textoErrores = juntados.toString("UTF-8")
            enPrincipal {
                if (estaVuelta != vuelta) return@enPrincipal
                proceso = null
                grupo = 0
                errores = textoErrores
                // Android devuelve 128 + la señal cuando a un proceso lo corta una señal
                val porSenal = codigo > 128 && codigo <= 128 + 64
                alTerminar?.invoke(codigo, porSenal)
            }
        }, "$etiqueta-espera").start()
        return true
    }

    private fun leer(flujo: InputStream, estaVuelta: Int, juntar: Boolean, enRetorno: Boolean) {
        val todo = ByteArrayOutputStream()
        val renglon = ByteArrayOutputStream()
        var primero = true
        fun entregar() {
            val texto = renglon.toString("UTF-8")
            renglon.reset()
            if (primero) {
                primero = false
                if (texto.startsWith("PID:")) {
                    grupo = texto.removePrefix("PID:").trim().toIntOrNull() ?: 0
                    return
                }
            }
            if (!juntar)
                enPrincipal { if (estaVuelta == vuelta) alRenglon?.invoke(texto) }
        }
        runCatching {
            flujo.use { entrada ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = entrada.read(buf)
                    if (n < 0) break
                    for (i in 0 until n) {
                        val b = buf[i]
                        if (b == '\n'.code.toByte() || (b == '\r'.code.toByte() && (enRetorno || primero))) {
                            entregar()
                        } else if (juntar && !primero) {
                            todo.write(b.toInt())
                        } else {
                            renglon.write(b.toInt())
                        }
                    }
                }
            }
        }
        if (renglon.size() > 0) entregar()
        if (juntar) {
            val bytes = todo.toByteArray()
            enPrincipal { if (estaVuelta == vuelta) salida = bytes }
        }
    }

    /** SIGTERM a todo el grupo: el programa puede cerrar bien (yt-dlp borra lo que quedó a medias). */
    fun terminar() = senal(OsConstants.SIGTERM)

    /** SIGKILL a todo el grupo, sin esperar (al cerrar la app). */
    fun matar() = senal(OsConstants.SIGKILL)

    private fun senal(numero: Int) {
        val p = proceso ?: return
        val g = grupo
        if (g > 0) runCatching { Os.kill(-g, numero) }
        else if (numero == OsConstants.SIGKILL) p.destroyForcibly() else p.destroy()
    }
}
