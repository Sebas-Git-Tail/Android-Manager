// Direcciones del servidor de la casa (comun-qt/red/ConfigServidor): lo que viene en el programa, pisado por
// https://bodrio.seb-dev.fyi/recursos/servidor.json (se guarda una copia en files/servidor.json, el mismo lugar
// que usaba la versión Qt, y se vuelve a pedir una vez por día).
//
// Las huellas SSH del servidor NO salen de ese archivo (ver huellasSsh()): si alguien lo cambiara, lo peor que
// podría pasar es que el respaldo no se conecte, nunca que la contraseña vaya a otro equipo.
package com.sebastian.comun.red

import android.content.Context
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.net.URI

object ConfigServidor {
    const val URL_CONFIG = "https://bodrio.seb-dev.fyi/recursos/servidor.json"
    // [0-9] y no \d: en Android (ICU) \d acepta también dígitos de otros alfabetos
    private val IP = Regex("""^[0-9]{1,3}(\.[0-9]{1,3}){3}$""")
    private val URL_VALIDA = Regex("""^https?://[A-Za-z0-9.\-]+(:[0-9]+)?(/[A-Za-z0-9._~%/\-]*)?$""")
    private val RUTA = Regex("""^/[A-Za-z0-9._/\-]+$""")
    private val USUARIO = Regex("""^[a-z_][a-z0-9_\-]*$""")

    // Huellas del servidor de respaldos (/etc/ssh/ssh_host_*_key.pub de la laptop). Si se reinstala el servidor,
    // actualizarlas acá, en comun-qt y en Arch-Linux-Manager (Scripts/actualizar-huellas-ssh.sh).
    private val HUELLAS = listOf(
        "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAII/sui5PwkogBYEpNwHnwBQ4tGEG4rIPi+iJlnNs1XJC",
        "ecdsa-sha2-nistp256 AAAAE2VjZHNhLXNoYTItbmlzdHAyNTYAAAAIbmlzdHAyNTYAAABBBPb+hIC7I3q7+IY2elPWZuOELWrtlBIzxC0xo/T7DAnj6vPdrcEDS9J3Z1VYKM1RsDvVGvFGybUi2h8jG1dRqOc=",
        "ssh-rsa AAAAB3NzaC1yc2EAAAADAQABAAABgQDKdoUWxkghfT0vPu72sgl7nmFQd/kIrdwu+m+82Yh5dcdbScExHkCLUP80L1JRXXF4dvJ4lzb6MlbVQknHripLzmcv5erlQSI9CLMzDPAOJCPCXgR1t1SvGc7yDTZ+mC992eBF6FcoA3CX0sIKlrA0ROiPSCJuaIjYTcZfjmhJ24yHj7FhqY38eXhmJUsJsR/jcOARArwJtx5o5II7zA/fzGDJV43Ak3QNkSIZo30nXlSFA6xR105UC4+qqLM1IXi69FH5tgLz+IvBW0ejhR2BmYGkyQ+8P5G75Tuwk10D9rpYd3Cwlirzdv/QhNPgY35Q6nlZVV4rWrAH2uZJftgPgXLPjTyTfM/X96/RenzJxzUOsH4LeuqSpOZ5g+HsFVGrZZfFj8r+namlHGrvvJNxTXrijmZ6cdm9TzOhqDaErg3u+gtEsY02ogN/WIJr3HEgUCfAX/dOub7YOXsI9xJJrJ7P8wi8IGaLNpLr9QaaXmhUTaCvOouKL2ci46LFVIU=",
    )

    @Volatile var usuario = "sebastian"; private set
    @Volatile var carpetaRespaldos = "/home/sebastian/Respaldos/"; private set      // termina en «/»
    @Volatile var webPublica = "https://bodrio.seb-dev.fyi"; private set
    @Volatile var ipLocal = "192.168.100.14"; private set
    @Volatile var ipTailscale = "100.101.213.44"; private set
    @Volatile var bodrio = listOf("https://bodrio.seb-dev.fyi/Web/Videos/Bodrio/", "https://archlinux.tail0dedb3.ts.net/Web/Videos/Bodrio/"); private set
    private var copia: File? = null

    fun iniciar(contexto: Context) {
        val f = File(contexto.filesDir, "servidor.json")
        copia = f
        if (f.exists()) runCatching { aplicar(f.readText()) }
    }

    fun aplicar(json: String): Boolean {
        val d = try { JSONObject(json) } catch (_: JSONException) { return false }
        if (d.optInt("version") != 1) return false
        d.optString("usuario").takeIf { USUARIO.matches(it) }?.let { usuario = it }
        d.optString("respaldos").takeIf { RUTA.matches(it) && ".." !in it }?.let { carpetaRespaldos = if (it.endsWith("/")) it else "$it/" }
        d.optString("web_publica").takeIf { URL_VALIDA.matches(it) }?.let { webPublica = it }
        d.optString("ip_local").takeIf { IP.matches(it) }?.let { ipLocal = it }
        d.optString("ip_tailscale").takeIf { IP.matches(it) }?.let { ipTailscale = it }
        val lista = d.optJSONArray("bodrio")
        if (lista != null) {
            val b = (0 until lista.length()).map { lista.optString(it) }.filter { URL_VALIDA.matches(it) }
                .map { if (it.endsWith("/")) it else "$it/" }
            if (b.isNotEmpty()) bodrio = b
        }
        return true
    }

    /** Bloqueante. Si la copia tiene menos de un día (y no se fuerza), no hace nada. */
    fun actualizar(forzar: Boolean = false) {
        val f = copia ?: return
        if (!forzar && f.exists() && System.currentTimeMillis() - f.lastModified() < 24 * 3600 * 1000L) return
        val r = Http.pedir(URL_CONFIG)
        if (r.codigo != 200 || !aplicar(r.texto)) return
        runCatching {
            val tmp = File(f.path + ".tmp")
            tmp.writeBytes(r.cuerpo)
            tmp.renameTo(f)
        }
    }

    /** Para SSH: primero la red de casa y, si no contesta, Tailscale. */
    fun ipsSsh(): List<String> = listOf(ipLocal, ipTailscale)

    /** Líneas para un known_hosts con las huellas del servidor, una por nombre (para dbclient, una IP por línea). */
    fun huellasSsh(nombres: List<String>): List<String> = nombres.flatMap { n -> HUELLAS.map { "$n $it" } }

    /** La dirección pública primero y después las de los videos de Bodrio (Tailscale), sin repetir. Terminan en «/». */
    fun raices(): List<String> {
        val raices = mutableListOf<String>()
        for (u in listOf(webPublica) + bodrio) {
            val r = runCatching { URI(u).resolve("/").toString() }.getOrNull() ?: continue
            if (r !in raices) raices += r
        }
        return raices
    }
}
