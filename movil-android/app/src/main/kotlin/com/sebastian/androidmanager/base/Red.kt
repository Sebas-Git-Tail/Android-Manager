// Pedidos HTTP de «Bajar con el servidor» (lo que hacía comun/red/ClienteHttp en la versión Qt): en un hilo aparte y la
// respuesta en el hilo principal. Las descargas de archivos se pueden cortar por su ruta.
package com.sebastian.androidmanager.base

import com.sebastian.comun.red.Http
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

object Red {
    private val cortadas = ConcurrentHashMap.newKeySet<String>()

    /** GET; [alResponder] recibe el código (0 si no se pudo conectar) y el cuerpo. */
    fun pedir(url: String, alResponder: (Int, ByteArray) -> Unit) {
        aparte("http", { Http.pedir(url) }) { alResponder(it.codigo, it.cuerpo) }
    }

    /** POST con JSON (o vacío). */
    fun enviar(url: String, json: String, segundos: Int = 20, alResponder: (Int, ByteArray) -> Unit) {
        aparte("http", { Http.enviar(url, json.toByteArray(Charsets.UTF_8), segundos) }) { alResponder(it.codigo, it.cuerpo) }
    }

    /**
     * Baja a [ruta] tal cual (el que llama decide el nombre; para ver cuánto lleva, mira el tamaño del archivo).
     * Código 200 si salió bien, el de HTTP si el servidor dijo otra cosa, 0 si se cortó la conexión o se canceló.
     */
    fun descargar(url: String, ruta: String, alTerminar: (Int) -> Unit) {
        cortadas.remove(ruta)
        aparte("descarga", { bajar(url, File(ruta)) }) { alTerminar(it) }
    }

    /** Corta la descarga que escribe en [ruta]: su aviso de fin llega igual (con código 0). */
    fun cancelarDescarga(ruta: String) {
        cortadas.add(ruta)
    }

    private fun bajar(url: String, destino: File): Int {
        var c: HttpURLConnection? = null
        return try {
            c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 20_000
            c.readTimeout = 60_000
            c.setRequestProperty("User-Agent", Http.agente)
            val codigo = c.responseCode
            if (codigo != 200) return codigo
            c.inputStream.use { entrada ->
                destino.outputStream().use { salida ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (destino.path in cortadas) return 0
                        val n = entrada.read(buf)
                        if (n < 0) break
                        salida.write(buf, 0, n)
                    }
                }
            }
            200
        } catch (_: IOException) {
            0
        } finally {
            cortadas.remove(destino.path)
            c?.disconnect()
        }
    }
}
