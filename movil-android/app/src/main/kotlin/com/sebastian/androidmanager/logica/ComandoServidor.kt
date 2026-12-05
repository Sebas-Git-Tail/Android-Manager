// Lo que comparten Respaldo, Servidor y Minecraft para hablar con el servidor por SSH (dbclient de Dropbear).
package com.sebastian.androidmanager.logica

import com.sebastian.androidmanager.base.Proceso
import com.sebastian.androidmanager.base.aparte
import com.sebastian.comun.red.ConfigServidor
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

object BuscarServidor {
    private const val ESPERA_MS = 2000

    /**
     * Prueba el puerto de SSH de cada dirección, en orden (primero la red de casa, después Tailscale). [alTerminar]
     * recibe la primera que contesta, o null si ninguna (o si [cancelado] se puso verdadero mientras tanto).
     */
    fun probar(direcciones: List<String>, cancelado: () -> Boolean, alTerminar: (String?) -> Unit) {
        aparte("buscar-servidor", {
            direcciones.firstOrNull { ip ->
                !cancelado() && runCatching { Socket().use { it.connect(InetSocketAddress(ip, 22), ESPERA_MS) } }.isSuccess
            }
        }) { alTerminar(it) }
    }

    /** known_hosts de dbclient (en $HOME/.ssh de la app) con las huellas del servidor para sus IP: no acepta otro equipo. */
    fun escribirHuellas(home: File) {
        val ssh = File(home, ".ssh")
        ssh.mkdirs()
        runCatching { File(ssh, "known_hosts").writeText(ConfigServidor.huellasSsh(ConfigServidor.ipsSsh()).joinToString("\n") + "\n") }
    }
}

/**
 * Un pedido al servidor con la clave limitada del celular (la de la sección Servidor): busca el servidor, corre dbclient
 * con el pedido y avisa cada línea que contesta. Lo que corre allá lo decide acciones-servidor.sh (command= en
 * authorized_keys): el pedido es solo el nombre de la acción y sus datos. Lo usa Minecraft, que tiene varios a la vez
 * (la acción en curso, la consola en vivo, quién está conectado y los comandos).
 */
class ComandoServidor(private val herramientas: Herramientas, private val archivoClave: () -> String, etiqueta: String) {
    enum class Resultado { Bien, Fallo, Rechazada, HuellaDistinta, SinServidor, Cancelado }

    companion object {
        // La última dirección que contestó: se prueba primero (con varios pedidos seguidos no se espera cada vez a que
        // falle la de casa estando afuera)
        private var ultimoServidor = ""

        /** Texto para mostrar cuando no salió bien (vacío si salió bien o se canceló). */
        fun explicar(resultado: Resultado, codigo: Int): String = when (resultado) {
            Resultado.Bien, Resultado.Cancelado -> ""
            Resultado.Rechazada -> "El servidor todavía no autorizó este celular (sección Servidor: copiá la clave y autorizala con autorizar-equipo.sh)."
            Resultado.HuellaDistinta -> "El equipo que contestó no es el servidor (su huella no coincide). No se mandó nada."
            Resultado.SinServidor -> "No se encontró el servidor (ni en la red de casa ni por Tailscale)."
            Resultado.Fallo -> if (codigo == -1) "No se pudo ejecutar el cliente SSH." else "No se pudo terminar (código $codigo)."
        }
    }

    var alLinea: ((String) -> Unit)? = null
    /** Encontró el servidor y se conecta (la dirección: la de casa o la de Tailscale). */
    var alConectar: ((String) -> Unit)? = null
    var alTerminar: ((Resultado, Int) -> Unit)? = null

    private val proceso = Proceso(etiqueta).apply { unirSalidas = false }
    var ocupado = false; private set
    var pedido = ""; private set
    private var cancelado = false
    private var deCache = false     // se conectó a la dirección de la vez anterior, sin probarla

    init {
        proceso.alRenglon = { alLinea?.invoke(it.trim()) }
        proceso.alFallarInicio = { fin(Resultado.Fallo, -1) }
        proceso.alTerminar = { codigo, porSenal ->
            val error = proceso.errores
            when {
                cancelado -> fin(Resultado.Cancelado)
                codigo == 0 && !porSenal -> fin(Resultado.Bien)
                "No auth methods could be used" in error || "Permission denied" in error -> fin(Resultado.Rechazada, codigo)
                "Host key mismatch" in error || "not in known_hosts" in error -> fin(Resultado.HuellaDistinta, codigo)
                deCache && ("Connection" in error || "No route" in error || "Network is unreachable" in error) -> {
                    // La dirección de la vez anterior ya no anda (p. ej. el celular salió de casa): se busca de nuevo
                    ultimoServidor = ""
                    deCache = false
                    probar()
                }
                else -> fin(Resultado.Fallo, codigo)
            }
        }
    }

    fun iniciar(pedido: String) {
        if (ocupado) return
        ocupado = true
        cancelado = false
        this.pedido = pedido
        deCache = ultimoServidor.isNotEmpty() && ultimoServidor in ConfigServidor.ipsSsh()
        if (deCache) conectar(ultimoServidor) else probar()
    }

    private fun probar() {
        BuscarServidor.probar(ConfigServidor.ipsSsh(), { cancelado }) { servidor ->
            when {
                cancelado -> fin(Resultado.Cancelado)
                servidor == null -> fin(Resultado.SinServidor)
                else -> conectar(servidor)
            }
        }
    }

    private fun conectar(servidor: String) {
        BuscarServidor.escribirHuellas(herramientas.datos)
        ultimoServidor = servidor
        alConectar?.invoke(servidor)
        // Sin contraseña nunca: BatchMode y PasswordAuthentication=no
        proceso.iniciar(herramientas.dbclient(), listOf("-i", archivoClave(), "-T", "-o", "BatchMode=yes",
            "-o", "PasswordAuthentication=no", "${ConfigServidor.usuario}@$servidor", pedido), herramientas.ambiente())
    }

    fun cancelar() {
        if (!ocupado) return
        cancelado = true
        proceso.terminar()
    }

    /** Al cerrar la app: sin esperar. */
    fun matar() {
        cancelar()
        proceso.matar()
    }

    private fun fin(resultado: Resultado, codigo: Int = 0) {
        if (resultado == Resultado.SinServidor || (resultado == Resultado.Fallo && codigo == -1)) ultimoServidor = ""
        ocupado = false
        alTerminar?.invoke(resultado, codigo)
    }
}
