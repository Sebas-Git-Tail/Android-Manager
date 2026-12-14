// Antes de cada respaldo o restauración: decide si el celular entra con su propia clave (ver nucleo/ClaveRespaldo) o con
// la contraseña del servidor (plan B, mientras el servidor no tenga la puerta).
//  1. Crea la clave la primera vez (dropbearkey, ed25519, en files/.ssh/id_respaldo; nunca sale del celular).
//  2. Le pregunta a la puerta cómo está («estado»). Activa y con esta carpeta: listo.
//  3. Si el servidor no la conoce, pide el alta por la web (POST /respaldo-alta/). Si queda pendiente y hay contraseña
//     escrita, la aprueba con la contraseña («respaldo-equipos.py alta --contrasena» por SSH).
//  4. Si el servidor no tiene nada de esto, sigue con la contraseña como antes.
package com.sebastian.androidmanager.logica

import com.sebastian.androidmanager.base.Plataforma
import com.sebastian.androidmanager.base.Proceso
import com.sebastian.androidmanager.base.Red
import com.sebastian.androidmanager.nucleo.ClaveRespaldo
import com.sebastian.comun.red.ConfigServidor
import java.io.File

class AccesoRespaldo(private val herramientas: Herramientas) {
    enum class Resultado { Clave, Contrasena, Error, Cancelado }

    private enum class Paso { Crear, Publica, Estado, AltaContrasena }

    private val proceso = Proceso("clave-respaldo").apply { unirSalidas = false }
    private val lineas = mutableListOf<String>()
    private var paso = Paso.Estado
    private var cancelado = false
    private var servidor = ""
    private var carpeta = ""
    private var nombre = ""
    private var contrasena = ""
    private var clavePublica = ""
    private var alTerminar: ((Resultado, String, Boolean) -> Unit)? = null

    init {
        proceso.alRenglon = { lineas += it.trim() }
        proceso.alTerminar = { codigo, porSenal -> termino(codigo, porSenal) }
        proceso.alFallarInicio = { error -> fin(Resultado.Error, "No se pudo ejecutar el cliente SSH: $error") }
    }

    fun archivoClave(): String = File(herramientas.datos, ".ssh/id_respaldo").path

    private fun opciones() = listOf("-i", archivoClave(), "-o", "BatchMode=yes", "-o", "PasswordAuthentication=no")

    /** Para «rsync -e»: dbclient con la clave (las rutas de la app no tienen espacios). */
    fun comandoRsync(): String = (listOf(herramientas.dbclient()) + opciones()).joinToString(" ")

    /** Argumentos de dbclient para una acción de la puerta (pc-prender, pc-apagar, estado…). */
    fun argumentosPuerta(servidor: String, accion: String): List<String> =
        opciones() + listOf("-T", "${ConfigServidor.usuario}@$servidor", accion)

    /**
     * [alTerminar]: el resultado, el mensaje para mostrar si es un error y si hay que llevar el foco a la contraseña.
     * Llega siempre una vez (también al cancelar).
     */
    fun preparar(servidor: String, carpeta: String, nombre: String, contrasena: String,
                 alTerminar: (Resultado, String, Boolean) -> Unit) {
        this.servidor = servidor
        this.carpeta = carpeta
        this.nombre = nombre
        this.contrasena = contrasena
        this.alTerminar = alTerminar
        cancelado = false
        val clave = File(archivoClave())
        if (clave.exists()) leerPublica() else crearClave(clave)
    }

    fun cancelar() {
        cancelado = true
        if (proceso.corriendo) proceso.terminar()
    }

    fun matar() {
        cancelado = true
        proceso.matar()
    }

    private fun correr(nuevo: Paso, programa: String, argumentos: List<String>, ambiente: Map<String, String>,
                       entrada: ByteArray? = null) {
        paso = nuevo
        lineas.clear()
        proceso.iniciar(programa, argumentos, ambiente, entrada = entrada)
    }

    private fun crearClave(clave: File) {
        clave.parentFile?.mkdirs()
        correr(Paso.Crear, herramientas.dropbearkey(), listOf("-t", "ed25519", "-f", clave.path, "-C", "respaldo@android"),
            herramientas.ambiente())
    }

    // Al crearla, dropbearkey deja también <clave>.pub; si no está, se le pide con «-y»
    private fun leerPublica() {
        val pub = File(archivoClave() + ".pub")
        val linea = runCatching { pub.readText().lines().firstOrNull { it.startsWith("ssh-") } }.getOrNull()
        if (linea != null) {
            clavePublica = linea.trim()
            consultarEstado()
        } else {
            correr(Paso.Publica, herramientas.dropbearkey(), listOf("-y", "-f", archivoClave()), herramientas.ambiente())
        }
    }

    private fun consultarEstado() {
        BuscarServidor.escribirHuellas(herramientas.datos)
        correr(Paso.Estado, herramientas.dbclient(), argumentosPuerta(servidor, "estado"), herramientas.ambiente())
    }

    private fun termino(codigo: Int, porSenal: Boolean) {
        if (cancelado || porSenal) return fin(Resultado.Cancelado)
        val errores = proceso.errores
        if ("Host key mismatch" in errores || "not in known_hosts" in errores || "Host key verification" in errores)
            return fin(Resultado.Error, "Del otro lado contestó un equipo que no es el servidor (la huella no coincide). " +
                "No se mandó nada.")
        when (paso) {
            Paso.Crear -> {
                val clave = File(archivoClave())
                if (codigo != 0 || !clave.exists()) {
                    clave.delete()
                    return fin(Resultado.Error, "No se pudo crear la clave del celular: ${errores.trim()}")
                }
                clave.setReadable(false, false); clave.setReadable(true, true)
                clave.setWritable(false, false); clave.setWritable(true, true)
                leerPublica()
            }
            Paso.Publica -> {
                clavePublica = lineas.firstOrNull { it.startsWith("ssh-") } ?: ""
                if (clavePublica.isEmpty()) fin(Resultado.Error, "No se pudo leer la clave del celular.")
                else consultarEstado()
            }
            // Si la puerta no conoce la clave, dbclient no entra («No auth methods»): se pide el alta
            Paso.Estado -> if (codigo == 0) decidir(ClaveRespaldo.leer(lineas), conAlta = true) else altaAutomatica()
            Paso.AltaContrasena -> {
                val r = ClaveRespaldo.leer(lineas)
                when {
                    codigo == 0 && r.estado.isNotEmpty() -> decidir(r, conAlta = false)
                    "auth" in errores.lowercase() || "password" in errores.lowercase() || "Permission denied" in errores ||
                        "Disconnect received" in errores ->
                        fin(Resultado.Error, "Contraseña incorrecta, volvé a escribirla.", true)
                    lineas.any { it.startsWith("ERROR ") } -> fin(Resultado.Error, "El servidor no aceptó la clave del celular: " +
                        r.motivo + ". Avisale a Sebastián.")
                    // El servidor todavía no tiene la puerta (versión vieja): sigue con la contraseña, como antes
                    else -> fin(Resultado.Contrasena)
                }
            }
        }
    }

    private fun decidir(r: ClaveRespaldo.Respuesta, conAlta: Boolean) {
        when (ClaveRespaldo.decidir(r, carpeta)) {
            ClaveRespaldo.Acceso.Clave -> fin(Resultado.Clave)
            ClaveRespaldo.Acceso.CarpetaDistinta -> fin(Resultado.Error, ClaveRespaldo.textoCarpetaDistinta(r, carpeta))
            ClaveRespaldo.Acceso.Pendiente ->
                if (contrasena.isNotEmpty() && paso != Paso.AltaContrasena) altaConContrasena()
                else fin(Resultado.Error, ClaveRespaldo.textoPendiente(r), true)
            ClaveRespaldo.Acceso.FaltaAlta -> if (conAlta) altaAutomatica() else sinAlta()
        }
    }

    private fun pedido() = ClaveRespaldo.pedidoAlta(clavePublica, nombre, ClaveRespaldo.huellas(Plataforma.idEquipo()), carpeta)

    private fun altaAutomatica() {
        paso = Paso.Estado
        Red.enviar("http://$servidor:${ClaveRespaldo.PUERTO_ALTA}/respaldo-alta/", pedido(), 30) { codigo, cuerpo ->
            if (cancelado) return@enviar fin(Resultado.Cancelado)
            val texto = cuerpo.toString(Charsets.UTF_8)
            val r = ClaveRespaldo.leer(texto)
            when {
                codigo == 200 && r.estado.isNotEmpty() -> decidir(r, conAlta = false)
                codigo == 400 && texto.startsWith("ERROR") && contrasena.isEmpty() ->
                    fin(Resultado.Error, "El servidor no aceptó la clave del celular: ${r.motivo}. Avisale a Sebastián.")
                else -> sinAlta()
            }
        }
    }

    // El alta automática no anduvo (servidor viejo, o lo rechazó): con la contraseña se intenta igual
    private fun sinAlta() {
        if (contrasena.isNotEmpty()) altaConContrasena()
        else fin(Resultado.Error, "Este celular todavía no tiene su clave en el servidor: escribí la contraseña del servidor " +
            "(es solo esta vez).", true)
    }

    private fun altaConContrasena() {
        BuscarServidor.escribirHuellas(herramientas.datos)
        // dbclient toma la contraseña de esta variable: no aparece en la lista de procesos
        correr(Paso.AltaContrasena, herramientas.dbclient(),
            listOf("-T", "${ConfigServidor.usuario}@$servidor", "${ClaveRespaldo.PUERTA} alta --contrasena"),
            herramientas.ambiente() + ("DROPBEAR_PASSWORD" to contrasena), pedido().toByteArray(Charsets.UTF_8))
    }

    private fun fin(resultado: Resultado, mensaje: String = "", enfocarContrasena: Boolean = false) {
        val aviso = alTerminar ?: return
        alTerminar = null
        aviso(resultado, mensaje, enfocarContrasena)
    }
}
