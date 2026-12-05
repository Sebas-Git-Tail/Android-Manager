// «Servidor»: le pide al servidor que corra una de sus acciones (miniaturas de Bodrio, páginas de descargas, páginas del
// Instituto), lo mismo que la sección Servidor del Manager de Linux.
//
// Solo para Sebastián: la sección no aparece hasta que se activa (dejando apretado el logo del menú). Al activarla, la
// app crea su propia clave SSH (dropbearkey, ed25519) en su carpeta privada y muestra la parte pública. En el servidor
// esa clave se autoriza con ~/Repo/Scripts/autorizar-equipo.sh, que la limita a acciones-servidor.sh (restrict,
// command=): con ella solo se pueden pedir esas acciones, ni siquiera abrir una terminal. Sin autorizar, el servidor la
// rechaza; nunca se usa una contraseña.
//
// Propiedades: activado, disponible, clavePublica, autorizado, ocupado, accionActual, estado, tipoEstado, salida.
package com.sebastian.androidmanager.logica

import com.sebastian.androidmanager.base.Ajustes
import com.sebastian.androidmanager.base.Objeto
import com.sebastian.androidmanager.base.Plataforma
import com.sebastian.androidmanager.base.Proceso
import com.sebastian.androidmanager.base.despues
import java.io.File

class Servidor(private val herramientas: Herramientas) : Objeto("Servidor") {
    companion object {
        private const val MAX_LINEAS = 200
        // Las que acepta acciones-servidor.sh (el servidor igual rechaza cualquier otra)
        private val ACCIONES = listOf("miniaturas-bodrio", "descargas", "indices-instituto")
        const val INFO = 0
        const val EXITO = 1
        const val ERROR = 2
    }

    /** Minecraft usa la misma clave limitada y se entera cuando se activa o desactiva. */
    var alCambiarActivado: (() -> Unit)? = null

    private val comando = ComandoServidor(herramientas, ::archivoClave, "servidor")
    private val salida = mutableListOf<String>()
    private var creandoClave = false

    val activado get() = bool("activado")

    init {
        this["activado"] = Ajustes.bool(Ajustes.SERVIDOR_ACTIVADO)
        this["disponible"] = disponible()
        this["clavePublica"] = ""
        this["autorizado"] = Ajustes.bool(Ajustes.SERVIDOR_AUTORIZADO)
        this["ocupado"] = false
        this["accionActual"] = ""
        this["estado"] = ""
        this["tipoEstado"] = INFO
        this["salida"] = ""
        comando.alLinea = { linea ->
            salida += linea
            while (salida.size > MAX_LINEAS) salida.removeAt(0)
            this["salida"] = salida.joinToString("\n")
        }
        comando.alTerminar = ::terminado
        comando.alConectar = { ip ->
            ponerEstado(if (ip == com.sebastian.comun.red.ConfigServidor.ipsSsh().first()) "Trabajando en el servidor…"
                        else "Trabajando en el servidor (por Tailscale)…")
        }
        if (activado) leerClavePublica()
    }

    fun archivoClave(): String = File(herramientas.datos, ".ssh/id_servidor").path
    private fun disponible() = File(herramientas.dbclient()).exists() && File(herramientas.dropbearkey()).exists()

    private fun ponerEstado(texto: String, tipo: Int = INFO) {
        this["estado"] = texto
        this["tipoEstado"] = tipo
    }

    // Al crearla, dropbearkey deja también <clave>.pub (con el comentario de -C). Si no está, se le pide con «-y», que
    // escribe «Public key portion is:», la clave en una línea y la huella. Corre aparte, sin frenar la interfaz.
    private fun leerClavePublica(alTerminar: (() -> Unit)? = null) {
        val pub = File(archivoClave() + ".pub")
        val linea = runCatching { pub.useLines { it.firstOrNull()?.trim() } }.getOrNull()
        if (linea != null && linea.startsWith("ssh-")) {
            this["clavePublica"] = linea
            alTerminar?.invoke()
            return
        }
        val lector = Proceso("dropbearkey-y").apply { unirSalidas = false }
        val renglones = mutableListOf<String>()
        var listo = false
        fun terminar() {
            if (listo) return
            listo = true
            this["clavePublica"] = renglones.firstOrNull { it.startsWith("ssh-") }?.trim() ?: ""
            alTerminar?.invoke()
        }
        lector.alRenglon = { renglones += it }
        lector.alTerminar = { _, _ -> terminar() }
        lector.alFallarInicio = { terminar() }
        despues(10_000) { if (!listo) lector.matar() }   // si se colgó, termina igual (sin clave)
        lector.iniciar(herramientas.dropbearkey(), listOf("-y", "-f", archivoClave()), herramientas.ambiente())
    }

    /** Crea la clave (si no está) y muestra la sección. */
    fun activar() {
        if (!disponible()) {
            ponerEstado("Esta versión de la app no incluye el cliente SSH.", ERROR)
            return
        }
        if (creandoClave) return
        val clave = File(archivoClave())
        if (clave.exists()) {
            terminarActivacion()
            return
        }
        clave.parentFile?.mkdirs()
        creandoClave = true
        ponerEstado("Creando la clave del celular…")
        val creador = Proceso("dropbearkey").apply { unirSalidas = false }
        var listo = false
        fun terminar(bien: Boolean) {
            if (listo) return
            listo = true
            creandoClave = false
            if (!bien) {
                clave.delete()    // si quedó a medias
                ponerEstado("No se pudo crear la clave del celular: ${creador.errores.trim()}", ERROR)
                return
            }
            clave.setReadable(false, false); clave.setReadable(true, true)
            clave.setWritable(false, false); clave.setWritable(true, true)
            terminarActivacion()
        }
        creador.alTerminar = { codigo, porSenal -> terminar(codigo == 0 && !porSenal) }
        creador.alFallarInicio = { terminar(false) }
        despues(30_000) { if (!listo) creador.matar() }
        // El comentario dice de qué celular es (se ve en «autorizar-equipo.sh --lista»)
        val celular = Plataforma.nombreDispositivo().replace(Regex("[^A-Za-z0-9._-]+"), "-")
        creador.iniciar(herramientas.dropbearkey(), listOf("-t", "ed25519", "-f", clave.path, "-C", "android-manager@$celular"),
            herramientas.ambiente())
    }

    private fun terminarActivacion() {
        leerClavePublica {
            if (texto("clavePublica").isEmpty()) {
                ponerEstado("No se pudo leer la clave del celular.", ERROR)
                return@leerClavePublica
            }
            if (texto("estado") == "Creando la clave del celular…") ponerEstado("")
            Ajustes.poner(Ajustes.SERVIDOR_ACTIVADO, true)
            this["activado"] = true
            alCambiarActivado?.invoke()
        }
    }

    /** Borra la clave: hay que volver a autorizar otra. */
    fun desactivar() {
        cancelar()
        File(archivoClave()).delete()
        File(archivoClave() + ".pub").delete()
        Ajustes.quitar(Ajustes.SERVIDOR_ACTIVADO)
        Ajustes.quitar(Ajustes.SERVIDOR_AUTORIZADO)
        this["clavePublica"] = ""
        salida.clear()
        this["salida"] = ""
        ponerEstado("")
        this["autorizado"] = false
        this["activado"] = false
        alCambiarActivado?.invoke()
    }

    /** miniaturas-bodrio, descargas o indices-instituto. */
    fun ejecutar(accion: String) {
        if (bool("ocupado") || accion !in ACCIONES || !activado) return
        this["accionActual"] = accion
        this["ocupado"] = true
        salida.clear()
        this["salida"] = ""
        ponerEstado("Buscando el servidor…")
        // Lo que se manda es solo el nombre de la acción: el comando lo decide el servidor (command= en authorized_keys)
        comando.iniciar(accion)
    }

    private fun terminado(resultado: ComandoServidor.Resultado, codigo: Int) {
        val ultima = salida.lastOrNull { it.isNotEmpty() } ?: ""
        when (resultado) {
            ComandoServidor.Resultado.Cancelado -> ponerEstado("Cancelado.")
            ComandoServidor.Resultado.Bien -> {
                Ajustes.poner(Ajustes.SERVIDOR_AUTORIZADO, true)
                ponerEstado(ultima.ifEmpty { "Listo." }, EXITO)
            }
            ComandoServidor.Resultado.Rechazada -> {
                Ajustes.poner(Ajustes.SERVIDOR_AUTORIZADO, false)
                ponerEstado("El servidor todavía no autorizó este celular. Copiá su clave y autorizala allá con autorizar-equipo.sh.", ERROR)
            }
            ComandoServidor.Resultado.HuellaDistinta ->
                ponerEstado("El equipo que contestó no es el servidor (su huella no coincide). No se mandó nada.", ERROR)
            ComandoServidor.Resultado.SinServidor ->
                ponerEstado("No se encontró el servidor (ni en la red de casa ni por Tailscale).", ERROR)
            ComandoServidor.Resultado.Fallo -> {
                if (codigo == -1) ponerEstado("No se pudo ejecutar el cliente SSH.", ERROR)
                else {
                    Ajustes.poner(Ajustes.SERVIDOR_AUTORIZADO, true)    // entró: el que falló fue el script
                    ponerEstado("El servidor no pudo terminar (código $codigo).", ERROR)
                }
            }
        }
        this["autorizado"] = Ajustes.bool(Ajustes.SERVIDOR_AUTORIZADO)
        this["accionActual"] = ""
        this["ocupado"] = false
    }

    fun cancelar() {
        if (bool("ocupado")) comando.cancelar()
    }

    /** Al cerrar la app: corta lo que haya sin esperar. */
    fun cortarAlSalir() = comando.matar()
}
