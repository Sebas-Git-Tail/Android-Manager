// «Respaldo»: copia el almacenamiento interno al servidor con rsync, lo mismo que General/Android/Respaldo.sh en el
// Manager de Linux. Como allá, lo que se borró del celular también se borra del respaldo (--delete). Cada celular
// respalda en la carpeta de su dueño: Respaldos/<persona>/<celular>/. Los dos nombres quedan guardados.
//
// Desde la 1.13.0, lo que el respaldo borra o pisa en el servidor no se pierde: va a la carpeta hermana
// <celular>.anteriores/<AAAA-MM-DD_HH-MM>/ y se borra a los 30 días (ver AnalisisRsync). Y se puede traer de vuelta al
// celular (restaurar): todo, una carpeta, o lo que quedó en «anteriores» de una fecha. La restauración no borra nada del
// celular ni pisa lo que allá sea más nuevo (--update).
//
// Desde la 1.17.0 el respaldo va primero al RAID de la PC de Sebastián y después al servidor (ver nucleo/RaidPc): si la
// PC está apagada o en reposo, el servidor la prende, y al terminar se apaga solo si estaba apagada del todo. Desde la
// 1.18.1, si la PC tarda en contestar va primero al servidor y después al RAID (ver nucleo/PasosRespaldo).
//
// Desde la 1.18.0 el celular entra con su propia clave, que solo sirve para su carpeta (ver nucleo/ClaveRespaldo y
// logica/AccesoRespaldo): la contraseña solo hace falta la primera vez si el servidor lo pide. Con la clave las rutas son
// relativas a la carpeta de la persona y todo pasa por la puerta del servidor («respaldo celular» / «raid celular»); con
// la contraseña (servidor viejo) todo sigue como antes.
//
// Propiedades: persona, celular, simular (el formulario), destino, ultimoRespaldo, disponible, ocupada, estado,
// tipoEstado, progreso, destinoRaid, archivo, avisos, cantidadAvisos, restaurando, listado, versiones.
package com.sebastian.androidmanager.logica

import com.sebastian.androidmanager.Recordatorio
import com.sebastian.androidmanager.base.Ajustes
import com.sebastian.androidmanager.base.Objeto
import com.sebastian.androidmanager.base.Plataforma
import com.sebastian.androidmanager.base.Proceso
import com.sebastian.androidmanager.base.Temporizador
import com.sebastian.androidmanager.nucleo.AnalisisRsync
import com.sebastian.androidmanager.nucleo.ClaveRespaldo
import com.sebastian.androidmanager.nucleo.PasosRespaldo
import com.sebastian.androidmanager.nucleo.PasosRespaldo.Paso
import com.sebastian.androidmanager.nucleo.RaidPc
import com.sebastian.androidmanager.nucleo.ResumenSimulacion
import com.sebastian.comun.red.ConfigServidor
import java.io.File
import java.time.LocalDateTime

class Respaldo(private val herramientas: Herramientas) : Objeto("Respaldo") {
    companion object {
        private const val DIAS_RECORDATORIO = 7
        private const val ORIGEN = "/sdcard/"
        private const val ESPERA_PC_MS = 12_000L    // si la PC no contesta en este tiempo, se empieza por el servidor
        const val INFO = 0
        const val EXITO = 1
        const val ERROR = 2

        private val PERSONA_VALIDA = Regex("^[a-z0-9][a-z0-9._-]*$")
        // Admite espacios y mayúsculas (Galaxy S22), pero no puede salirse de la carpeta de la persona
        private val CELULAR_VALIDO = Regex("^[^/\\\\.\\p{Cc}][^/\\\\\\p{Cc}]*$")
    }

    private enum class Modo { Respaldar, Listar, Restaurar }

    var alCambiarOcupada: (() -> Unit)? = null
    var alCambiarProgreso: (() -> Unit)? = null
    /** Ya no queda ningún pedido sobre la PC de un respaldo terminado (ver [esperandoPc]). */
    var alSoltarPc: (() -> Unit)? = null

    private val proceso = Proceso("rsync").apply { cortarEnRetorno = true }
    private var simulando = false        // lo que se eligió al empezar (no cambia a mitad de camino)
    private var contrasena = ""          // se guarda solo mientras se confirma y se busca el servidor (puede ir vacía)
    private var esperandoConfirmacion = false
    private val acceso = AccesoRespaldo(herramientas)
    private var conClave = false         // esta vez entra con la clave del celular (si no, con la contraseña)
    private var resumen = ResumenSimulacion()
    private var errorConexion = ""
    private val avisos = mutableListOf<String>()
    private var sinDatos = false         // rsync no llegó a recibir nada del servidor
    private var cancelado = false
    private var modo = Modo.Respaldar
    private var anterioresMovidos = 0    // archivos que en este respaldo pasaron a «anteriores»
    private var versionNueva = ""        // la carpeta de «anteriores» de este respaldo
    private val lineasListado = mutableListOf<String>()
    private var opciones = AnalisisRsync.OpcionesRestauracion()
    private var restaurarVersion = ""
    private var restaurarCarpeta = ""
    private var restaurados = 0
    private var pasos = PasosRespaldo(conPc = false, hayRutaRaid = false)
    private var pc: ConexionPc? = null      // la de este respaldo
    private val pcSueltas = mutableListOf<ConexionPc>()   // de respaldos ya terminados, que todavía esperan a la PC
    private val esperaPc = Temporizador(ESPERA_PC_MS) {
        pasos.pcTarda()?.let {
            anotar("La PC de Sebastián está apagada o en reposo: se está prendiendo. Mientras tanto se respalda en el servidor.")
            seguir(it)
        }
    }
    private var apagadoHeredado = false     // la PC la prendió un respaldo anterior y la apaga el que está en curso
    private var servidorActual = ""
    private var ultimaCopia = 0 to false    // cómo terminó la última copia: código y si se cortó
    // La misma fecha para «anteriores» en el RAID y en el servidor (si no, la copia diaria al RAID las ve distintas)
    private var momentoRespaldo = LocalDateTime.now()

    val ocupada get() = bool("ocupada")
    /** El respaldo terminó, pero falta apagar la PC que se estaba prendiendo: la app tiene que seguir viva. */
    val esperandoPc get() = pcSueltas.isNotEmpty()
    val estado get() = texto("estado")
    val tipoEstado get() = entero("tipoEstado")
    val progreso get() = entero("progreso", -1)
    val restaurando get() = bool("restaurando")

    init {
        this["persona"] = Ajustes.texto(Ajustes.RESPALDO_NOMBRE)
        // Se propone el nombre del dispositivo, pero una vez guardado es fijo: si cambiara solo cuando alguien
        // renombra el celular en Ajustes, el respaldo empezaría en otra carpeta
        this["celular"] = Ajustes.texto(Ajustes.RESPALDO_CELULAR, Plataforma.nombreDispositivo())
        this["simular"] = false
        this["disponible"] = herramientas.respaldoDisponible()
        this["ocupada"] = false
        this["restaurando"] = false
        this["estado"] = ""
        this["tipoEstado"] = INFO
        this["progreso"] = -1
        this["archivo"] = ""
        this["listado"] = false
        this["versiones"] = emptyList<Map<String, Any?>>()
        publicarAvisos()
        publicarNombres()
        publicarUltimo()

        proceso.alRenglon = { procesarLinea(it.trim()) }
        proceso.alTerminar = { codigo, porSenal -> terminoProceso(codigo, porSenal) }
        proceso.alFallarInicio = { error ->
            contrasena = ""
            ponerEstado("No se pudo ejecutar rsync: $error", ERROR)
            ponerProgreso(-1, "")
            soltarPc()
            ponerTrabajando(false)
        }
    }

    override fun alEscribir(clave: String, valor: Any?) {
        when (clave) {
            "persona", "celular" -> {
                guardarNombres()
                publicarNombres()
            }
        }
    }

    // El nombre es una carpeta del servidor: nada de barras ni «..», que la sacarían de Respaldos
    private fun persona(): String {
        val nombre = texto("persona").trim().lowercase()    // las carpetas van en minúsculas
        return if (PERSONA_VALIDA.matches(nombre)) nombre else ""
    }

    private fun celular(): String {
        val nombre = texto("celular").trim()
        // «….anteriores» es el nombre de las carpetas de versiones viejas: la limpieza de 30 días borraría lo de adentro
        // de un respaldo que se llamara así
        if (nombre.endsWith(".anteriores")) return ""
        return if (CELULAR_VALIDO.matches(nombre)) nombre else ""
    }

    private fun carpetaPersona() = ConfigServidor.carpetaRespaldos + persona() + "/"
    private fun rutaEnServidor() = carpetaPersona() + celular() + "/"

    private fun publicarNombres() {
        this["destino"] = if (persona().isEmpty() || celular().isEmpty()) "" else rutaEnServidor()
        this["destinoRaid"] = if (persona().isEmpty() || celular().isEmpty()) "" else RaidPc.rutaEnRaid(rutaEnServidor(), ConfigServidor.carpetaRespaldos)
    }

    // Se guardan apenas se escriben, para que sigan ahí al volver a abrir la app. Haberlos escrito no confirma el
    // destino: eso se pregunta antes de la primera copia real.
    private fun guardarNombres() {
        if (persona().isEmpty()) Ajustes.quitar(Ajustes.RESPALDO_NOMBRE) else Ajustes.poner(Ajustes.RESPALDO_NOMBRE, persona())
        if (celular().isEmpty()) Ajustes.quitar(Ajustes.RESPALDO_CELULAR) else Ajustes.poner(Ajustes.RESPALDO_CELULAR, celular())
    }

    /** Al cerrar la app: corta lo que haya sin esperar. */
    fun cortarAlSalir() {
        cancelar()
        proceso.matar()
        pc?.proceso?.matar()
        for (suelta in pcSueltas) suelta.proceso.matar()
        acceso.matar()
    }

    private fun ponerTrabajando(valor: Boolean) {
        if (ocupada == valor && restaurando == (valor && modo == Modo.Restaurar)) return
        this["ocupada"] = valor
        this["restaurando"] = valor && modo == Modo.Restaurar
        alCambiarOcupada?.invoke()
    }

    private fun ponerEstado(texto: String, tipo: Int = INFO) {
        this["estado"] = texto
        this["tipoEstado"] = tipo
        alCambiarProgreso?.invoke()
    }

    private fun ponerProgreso(progreso: Int, archivo: String) {
        this["progreso"] = progreso
        this["archivo"] = archivo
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

    // Lo que hace falta para cualquier conexión: los nombres de la carpeta (la contraseña es opcional desde la 1.18.0)
    @Suppress("UNUSED_PARAMETER")
    private fun revisarNombres(contrasenaEscrita: String): Boolean {
        if (ocupada) return false
        if (!herramientas.respaldoDisponible()) {
            ponerEstado("Esta versión de la app no incluye rsync ni el cliente SSH.", ERROR)
            return false
        }
        if (persona().isEmpty()) {
            ponerEstado("Escribí de quién es el celular: una palabra, con letras, números, punto o guion.", ERROR)
            emitir("enfocar", "persona")
            return false
        }
        if (celular().isEmpty()) {
            ponerEstado("Escribí un nombre para el celular, sin barras, sin empezar con un punto ni terminar en «.anteriores».", ERROR)
            emitir("enfocar", "celular")
            return false
        }
        return true
    }

    fun empezar(contrasenaEscrita: String) {
        if (!revisarNombres(contrasenaEscrita)) return
        // Con --delete, un origen que se ve vacío borraría todo el respaldo del servidor
        if (!Plataforma.tieneAccesoArchivos() || File(ORIGEN).list().isNullOrEmpty()) {
            ponerEstado("La app no puede leer el almacenamiento: falta dar acceso a los archivos (botón en la portada).", ERROR)
            return
        }
        ponerEstado("")
        modo = Modo.Respaldar
        contrasena = contrasenaEscrita
        simulando = bool("simular")
        // Una simulación no toca nada: ni pregunta ni guarda el destino
        if (!simulando && Ajustes.texto(Ajustes.RESPALDO_DESTINO_CONFIRMADO) != rutaEnServidor()) {
            // Por --delete, respaldar en la carpeta equivocada borraría lo que haya allí: se pregunta cada vez que el
            // destino cambia (la primera vez incluida). Respuesta: confirmarDestino()
            esperandoConfirmacion = true
            emitir("pedirConfirmacion", rutaEnServidor())
            return
        }
        continuar()
    }

    fun confirmarDestino(aceptado: Boolean) {
        if (ocupada || !esperandoConfirmacion || modo != Modo.Respaldar) return
        esperandoConfirmacion = false
        if (!aceptado) {
            contrasena = ""
            return
        }
        Ajustes.poner(Ajustes.RESPALDO_DESTINO_CONFIRMADO, rutaEnServidor())
        continuar()
    }

    private fun continuar() {
        emitir("contrasenaUsada")    // no queda escrita en la página
        cancelado = false
        errorConexion = ""
        sinDatos = false
        anterioresMovidos = 0
        restaurados = 0
        lineasListado.clear()
        pasos = PasosRespaldo(conPc = false, hayRutaRaid = false)
        ultimaCopia = 0 to false
        momentoRespaldo = LocalDateTime.now()
        resumen = ResumenSimulacion()
        avisos.clear()
        publicarAvisos()
        ponerProgreso(0, "")
        ponerEstado("Buscando el servidor…")
        ponerTrabajando(true)
        BuscarServidor.probar(ConfigServidor.ipsSsh(), { cancelado }) { servidor ->
            if (servidor == null || cancelado) {
                ponerEstado(if (cancelado) textoCancelado() else "No se encontró el servidor (ni en la red de casa ni por Tailscale).",
                    if (cancelado) INFO else ERROR)
                contrasena = ""
                ponerProgreso(-1, "")
                ponerTrabajando(false)
            } else {
                servidorActual = servidor
                revisarAcceso(servidor)
            }
        }
    }

    // La clave del celular (o la contraseña, si el servidor todavía no tiene la puerta): ver AccesoRespaldo
    private fun revisarAcceso(servidor: String) {
        ponerEstado("Revisando la clave del celular en el servidor…")
        acceso.preparar(servidor, ClaveRespaldo.carpeta(persona(), celular()), celular(), contrasena) { resultado, mensaje, enfocar ->
            when (resultado) {
                AccesoRespaldo.Resultado.Clave, AccesoRespaldo.Resultado.Contrasena -> {
                    conClave = resultado == AccesoRespaldo.Resultado.Clave
                    if (!conClave) anotar("El servidor todavía no tiene las claves de los equipos: se usa la contraseña.")
                    // Un respaldo de verdad va también al RAID de la PC (una simulación o restaurar, solo con el servidor)
                    if (modo == Modo.Respaldar && !simulando) prenderPc(servidor) else copiar(servidor)
                }
                AccesoRespaldo.Resultado.Cancelado -> {
                    contrasena = ""
                    ponerProgreso(-1, "")
                    ponerEstado(textoCancelado())
                    ponerTrabajando(false)
                }
                AccesoRespaldo.Resultado.Error -> {
                    contrasena = ""
                    ponerProgreso(-1, "")
                    ponerEstado(mensaje, ERROR)
                    ponerTrabajando(false)
                    if (enfocar) emitir("enfocar", "contrasena")
                }
            }
        }
    }

    /** Los pedidos sobre la PC (prenderla, apagarla), que hace el servidor: corren aparte de la copia. */
    private inner class ConexionPc(private val servidor: String, private val clave: Boolean, private var contrasena: String) {
        val proceso = Proceso("pc")

        // comando: el script (con la contraseña) o la acción de la puerta (con la clave)
        fun pedir(comando: String, accionPuerta: String, alTerminar: (Int, List<String>) -> Unit) {
            val lineas = mutableListOf<String>()
            proceso.alRenglon = { lineas += it.trim() }
            proceso.alTerminar = { codigo, _ -> alTerminar(codigo, lineas) }
            proceso.alFallarInicio = { alTerminar(-1, lineas) }
            BuscarServidor.escribirHuellas(herramientas.datos)
            if (clave)
                proceso.iniciar(herramientas.dbclient(), acceso.argumentosPuerta(servidor, accionPuerta), herramientas.ambiente())
            else
                proceso.iniciar(herramientas.dbclient(), listOf("-T", "${ConfigServidor.usuario}@$servidor", comando),
                    herramientas.ambiente() + ("DROPBEAR_PASSWORD" to contrasena))
        }

        fun olvidar() {
            contrasena = ""
        }
    }

    private fun prenderPc(servidor: String) {
        pasos = PasosRespaldo(conPc = true, hayRutaRaid = RaidPc.rutaEnRaid(rutaEnServidor(), ConfigServidor.carpetaRespaldos).isNotEmpty())
        ponerProgreso(-1, "")
        ponerEstado("Buscando la PC de Sebastián para respaldar también en su RAID…")
        if (apagadoHeredado) pasos.heredarApagado()
        apagadoHeredado = false
        val esta = ConexionPc(servidor, conClave, contrasena)
        pc = esta
        esta.pedir(RaidPc.PRENDER, "pc-prender") { _, lineas ->
            val estado = RaidPc.estado(lineas)
            if (esta === pc) {
                esperaPc.parar()
                anotar(RaidPc.aviso(estado))
                pasos.pcContesto(estado)?.let { seguir(it) }
            } else {
                contestoTarde(esta, estado)
            }
        }
        esperaPc.empezar()
    }

    // El respaldo terminó. Si la PC todavía se está prendiendo, su pedido sigue aparte para poder apagarla cuando aparezca.
    private fun soltarPc() {
        esperaPc.parar()
        val esta = pc ?: return
        pc = null
        if (pasos.pcEnCamino) pcSueltas += esta else esta.olvidar()
    }

    // La PC se prendió por un respaldo que ya terminó (se canceló la espera): no tiene que quedar prendida. Si hay otro
    // respaldo en curso que también la usa, la apaga ese cuando termine.
    private fun contestoTarde(cual: ConexionPc, estado: RaidPc.Estado) {
        val listo = {
            cual.olvidar()
            pcSueltas -= cual
            alSoltarPc?.invoke()
        }
        when {
            !RaidPc.seApaga(estado) -> listo()
            pc != null -> {
                pasos.heredarApagado()
                listo()
            }
            // Otro respaldo recién empezado que todavía no llegó a la PC: la apaga ese
            ocupada && modo == Modo.Respaldar && !simulando -> {
                apagadoHeredado = true
                listo()
            }
            else -> cual.pedir(RaidPc.APAGAR, "pc-apagar") { _, _ -> listo() }
        }
    }

    private fun seguir(paso: Paso) {
        when (paso) {
            Paso.BuscarPc -> {}
            Paso.Raid, Paso.Servidor -> {
                errorConexion = ""
                sinDatos = false
                ponerProgreso(0, "")
                copiar(servidorActual)
            }
            Paso.EsperarPc -> {
                ponerProgreso(-1, "")
                ponerEstado("Tu respaldo ya está guardado en el servidor. Falta la segunda copia, en la PC de Sebastián, que se está " +
                    "prendiendo. Si no querés esperar, podés cancelar sin perder nada.")
            }
            Paso.ApagarPc -> {
                // Si este respaldo prendió la PC estando apagada, se apaga antes de dar el resultado (pase lo que pase)
                ponerProgreso(-1, "")
                ponerEstado("Apagando la PC de Sebastián (estaba apagada antes del respaldo)…")
                pc?.pedir(RaidPc.APAGAR, "pc-apagar") { codigo, lineas ->
                    for (linea in RaidPc.avisosApagado(codigo, lineas)) anotar(linea)
                    seguir(pasos.terminoApagado())
                } ?: seguir(pasos.terminoApagado())
            }
            Paso.Fin -> terminarTodo()
        }
    }

    private fun copiar(servidor: String) {
        BuscarServidor.escribirHuellas(herramientas.datos)
        if (servidor != ConfigServidor.ipsSsh().first())
            anotar("Conectando por Tailscale ($servidor).")
        val argumentos = when (modo) {
            Modo.Respaldar -> {
                val raid = pasos.paso == Paso.Raid
                val destino = if (raid) RaidPc.rutaEnRaid(rutaEnServidor(), ConfigServidor.carpetaRespaldos) else rutaEnServidor()
                anotar("$ORIGEN → " + (if (raid) "RAID de la PC: " else "$servidor:") + destino)
                ponerEstado(when {
                    simulando -> "Simulando el respaldo (no cambia nada)…"
                    raid -> "Respaldando en el RAID de la PC…"
                    pasos.pcEnCamino || RaidPc.hayRaid(pasos.estadoPc) -> "Respaldando en el servidor…"
                    else -> "Respaldando…"
                })
                argumentosRespaldo(servidor, raid)
            }
            Modo.Listar -> {
                ponerProgreso(-1, "")
                ponerEstado("Buscando los respaldos en el servidor…")
                argumentosListado(servidor)
            }
            Modo.Restaurar -> {
                ponerEstado("Restaurando…")
                argumentosRestauracion(servidor)
            }
        }
        // dbclient toma la contraseña de esta variable: no aparece en la lista de procesos
        // (la contraseña se borra al terminar todo: un respaldo la usa para la PC, el RAID y el servidor)
        val variables = if (conClave) herramientas.ambiente() else herramientas.ambiente() + ("DROPBEAR_PASSWORD" to contrasena)
        proceso.iniciar(herramientas.rsync(), argumentos, variables)
    }

    // raid: la misma copia, pero hasta el RAID de la PC por rsync-al-raid.sh (las versiones viejas del RAID las limpia la
    // copia diaria del servidor a la PC, así que ahí no va la limpieza de 30 días)
    private fun argumentosRespaldo(servidor: String, raid: Boolean = false): List<String> {
        val ahora = momentoRespaldo    // la misma hora para la carpeta y el aviso (y para el RAID y el servidor)
        versionNueva = AnalisisRsync.nombreVersion(ahora)
        if (conClave) return argumentosRespaldoClave(servidor, raid)
        val argumentos = mutableListOf(
            "-ah", "--info=progress2,name1,backup1",
            // sin esto, rsync escribe las tildes de los nombres como \#303\#261
            "-8",
            // Sin -y: dbclient solo acepta al servidor si su huella está en known_hosts, y ese archivo lo escribe
            // escribirHuellas() con las huellas que trae la app (nunca se acepta otro equipo)
            "-e", herramientas.dbclient(),
            // la ruta puede tener espacios (el nombre del celular)
            "--protect-args",
            // la carpeta de la persona puede no existir todavía
            "--mkpath",
            "--exclude", "Android/obb",
            "--exclude", "Android/data",
            "--delete",
            // Lo que --delete borra o la copia pisa va a <celular>.anteriores/<fecha>/ (fuera del respaldo, así --delete
            // no lo toca)
            "--backup", AnalisisRsync.argumentoBackupDir(celular(), ahora),
        )
        // Y las versiones de más de 30 días se borran antes de empezar (en la misma conexión)
        val limpieza = AnalisisRsync.rsyncPathConLimpieza(carpetaPersona())
        if (raid) argumentos += "--rsync-path=${RaidPc.RSYNC}"
        else if (limpieza.isNotEmpty() && !simulando) argumentos += "--rsync-path=$limpieza"
        if (simulando) argumentos += listOf("--dry-run", "--itemize-changes", "--stats", "--info=del1")
        val destino = if (raid) RaidPc.rutaEnRaid(rutaEnServidor(), ConfigServidor.carpetaRespaldos) else rutaEnServidor()
        argumentos += listOf(ORIGEN, "${ConfigServidor.usuario}@$servidor:$destino")
        return argumentos
    }

    // Con la clave: lo mismo, pero rsync del servidor es la puerta (encerrada en la carpeta de la persona, así que el
    // destino es relativo a ella). Sin --protect-args: rsync 3.2.4+ ya pasa los nombres escapados y la puerta lo rechaza.
    // La limpieza de 30 días la hace la puerta antes de cada respaldo.
    private fun argumentosRespaldoClave(servidor: String, raid: Boolean): List<String> {
        val argumentos = mutableListOf(
            "-ah", "--info=progress2,name1,backup1", "-8",
            "-e", acceso.comandoRsync(),
            "--mkpath",
            "--exclude", "Android/obb",
            "--exclude", "Android/data",
            "--delete",
            "--backup", ClaveRespaldo.argumentoBackupDir(celular(), versionNueva),
            ClaveRespaldo.rsyncPath(raid),
        )
        if (simulando) argumentos += listOf("--dry-run", "--itemize-changes", "--stats", "--info=del1")
        argumentos += listOf(ORIGEN, "${ConfigServidor.usuario}@$servidor:${celular()}/")
        return argumentos
    }

    // Solo las carpetas de primer nivel del respaldo y de cada versión de «anteriores» (no los archivos)
    private fun argumentosListado(servidor: String) =
        if (conClave)
            listOf("--list-only", "-r", "-8", "-e", acceso.comandoRsync(), ClaveRespaldo.rsyncPath(false)) +
                AnalisisRsync.filtrosListado(celular()) + ClaveRespaldo.origenesListado("${ConfigServidor.usuario}@$servidor", celular())
        else
            listOf("--list-only", "-r", "-8", "-e", herramientas.dbclient(), "--protect-args") +
                AnalisisRsync.filtrosListado(celular()) + "${ConfigServidor.usuario}@$servidor:${carpetaPersona()}"

    // Del servidor al celular, sin --delete: no se borra nada del celular, y --update no pisa lo que acá sea más nuevo.
    // Sin -a: en /sdcard no se pueden poner dueños ni permisos (daría «algunos archivos fallaron»)
    private fun argumentosRestauracion(servidor: String): List<String> {
        if (conClave) {
            val destino = if (restaurarCarpeta.isEmpty()) ORIGEN else "$ORIGEN$restaurarCarpeta/"
            return listOf("-rth", "--update", "--info=progress2,name1", "-8", "-e", acceso.comandoRsync(), ClaveRespaldo.rsyncPath(false),
                "--exclude", "Android/obb", "--exclude", "Android/data",
                "${ConfigServidor.usuario}@$servidor:" + ClaveRespaldo.origenRestauracion(celular(), restaurarVersion, restaurarCarpeta), destino)
        }
        var origen = if (restaurarVersion.isEmpty()) rutaEnServidor()
                     else carpetaPersona() + AnalisisRsync.carpetaAnteriores(celular()) + "/" + restaurarVersion + "/"
        var destino = ORIGEN
        if (restaurarCarpeta.isNotEmpty()) {
            origen += "$restaurarCarpeta/"
            destino += "$restaurarCarpeta/"
        }
        return listOf("-rth", "--update", "--info=progress2,name1", "-8", "-e", herramientas.dbclient(), "--protect-args",
            "--exclude", "Android/obb", "--exclude", "Android/data", "${ConfigServidor.usuario}@$servidor:$origen", destino)
    }

    /** Restaurar, paso 1: qué hay en el servidor (cada vez con la contraseña, como el respaldo). */
    fun listar(contrasenaEscrita: String) {
        if (!revisarNombres(contrasenaEscrita)) return
        modo = Modo.Listar
        opciones = AnalisisRsync.OpcionesRestauracion()
        publicarRestauracion()
        contrasena = contrasenaEscrita
        simulando = false
        continuar()
    }

    private fun publicarRestauracion() {
        this["listado"] = opciones.hayRespaldo
        // [{nombre, texto}], la más nueva primero
        this["versiones"] = opciones.versiones.map { mapOf("nombre" to it, "texto" to AnalisisRsync.textoVersion(it)) }
    }

    /** Las carpetas del respaldo actual (version "") o de una versión de «anteriores». */
    fun carpetas(version: String): List<String> =
        if (version.isEmpty()) opciones.carpetasActual else opciones.carpetasVersion[version] ?: emptyList()

    fun descripcionRestauracion(version: String, carpeta: String): String {
        val desde = if (version.isEmpty()) "del respaldo de «${celular()}»"
                    else "de lo que el respaldo del ${AnalisisRsync.textoVersion(version)} sacó o reemplazó (en «anteriores»)"
        val que = if (carpeta.isEmpty()) "Todo lo que hay" else "La carpeta «$carpeta»"
        return "$que $desde vuelve al celular (${ORIGEN + carpeta})."
    }

    fun restaurar(contrasenaEscrita: String, version: String, carpeta: String) {
        if (!revisarNombres(contrasenaEscrita)) return
        // Solo lo que se vio en el servidor (y nada que se salga de la carpeta)
        if (!opciones.hayRespaldo || (version.isNotEmpty() && version !in opciones.versiones) ||
            (carpeta.isNotEmpty() && carpeta !in carpetas(version)) || '/' in carpeta || carpeta == ".." || carpeta == ".") {
            ponerEstado("Primero tocá «Ver qué hay en el servidor».", ERROR)
            return
        }
        if (!Plataforma.tieneAccesoArchivos()) {
            ponerEstado("La app no puede escribir en el almacenamiento: falta dar acceso a los archivos (botón en la portada).", ERROR)
            return
        }
        if (carpeta.isNotEmpty()) File(ORIGEN + carpeta).mkdirs()
        modo = Modo.Restaurar
        restaurarVersion = version
        restaurarCarpeta = carpeta
        contrasena = contrasenaEscrita
        simulando = false
        continuar()
    }

    private fun textoCancelado() = when (modo) {
        Modo.Listar -> "Búsqueda cancelada."
        Modo.Restaurar -> "Restauración cancelada (lo que ya llegó al celular queda)."
        Modo.Respaldar -> "Respaldo cancelado."
    }

    fun cancelar() {
        if (!ocupada) return
        cancelado = true
        ponerEstado("Cancelando…")
        proceso.terminar()
        acceso.cancelar()
        pasos.cancelar()?.let { seguir(it) }    // solo se esperaba a la PC: no hay ninguna copia que cortar
    }

    private fun procesarLinea(linea: String) {
        if (linea.isEmpty()) return
        if (simulando && resumen.procesar(linea)) return
        val porcentaje = AnalisisRsync.porcentaje(linea)   // «2.00MB  99%  2.00GB/s ...»
        val dbclient = herramientas.dbclient()
        when {
            porcentaje >= 0 -> ponerProgreso(porcentaje, texto("archivo"))
            linea.startsWith(dbclient) -> {
                // dbclient empieza sus mensajes con su ruta, que es larguísima
                val mensaje = linea.substring(minOf(linea.length, dbclient.length + 1)).trim()
                if (mensaje.isNotEmpty()) {
                    errorConexion = mensaje
                    anotar(mensaje)
                }
            }
            linea.startsWith("IO error") -> anotar(linea)
            // La puerta del servidor rechazó el pedido (o el celular espera aprobación): el motivo va a los avisos
            linea.startsWith("respaldo-equipos:") || linea.startsWith("PENDIENTE ") -> {
                errorConexion = linea
                anotar(linea)
            }
            // rrsync del servidor (con la clave): p. ej. «/usr/bin/rrsync error: … No such file or directory» si el celular
            // todavía no respaldó nunca (terminarTodo lo busca en los avisos)
            "rrsync error" in linea -> anotar(linea)
            linea.startsWith("rsync") -> {
                if ("(0 bytes received so far)" in linea) sinDatos = true
                anotar(linea)
            }
            modo == Modo.Listar -> lineasListado += linea
            AnalisisRsync.esPasoAAnteriores(linea) -> if (pasos.paso != Paso.Raid) anterioresMovidos++   // se cuentan los del servidor
            simulando -> {}     // el resto son las estadísticas de rsync, que no son nombres de archivo
            !AnalisisRsync.esEncabezado(linea) && !linea.startsWith("(new) backup_dir") && !linea.startsWith("created ") &&
                !linea.startsWith("deleting ") -> {
                if (modo == Modo.Restaurar && !linea.endsWith('/')) restaurados++
                ponerProgreso(progreso, linea)    // la página lo recorta por el medio
            }
        }
    }

    private fun terminoProceso(codigo: Int, porSenal: Boolean) {
        val cortada = cancelado || porSenal
        val eraRaid = pasos.paso == Paso.Raid
        val yaEstaba = pasos.codigoServidor != null
        if (!eraRaid) ultimaCopia = codigo to cortada
        val siguiente = pasos.terminoCopia(codigo, cortada)
        if (eraRaid) {
            if (cortada) ultimaCopia = codigo to true
            else if (PasosRespaldo.termino(codigo)) anotar("Copia en el RAID de la PC: lista.")
            else anotar("No se pudo copiar todo al RAID de la PC (código $codigo). El respaldo del servidor no depende de eso, y el RAID se pone al día solo, más tarde.")
            anotar("")
        } else if (modo == Modo.Respaldar && !simulando && !yaEstaba && pasos.codigoServidor != null) {
            // Con la copia del servidor el respaldo ya está hecho, aunque falte la de la PC
            anotarRespaldoHecho()
        }
        seguir(siguiente)
    }

    private fun terminarTodo() {
        // Si la copia del servidor se hizo, ese es el resultado: lo de la PC (o cancelar la espera) no lo cambia
        val hecho = pasos.codigoServidor
        val codigo = hecho ?: ultimaCopia.first
        val cortado = hecho == null && (cancelado || ultimaCopia.second)
        val sinSegundaCopia = cancelado && !pasos.raidHecho
        soltarPc()
        contrasena = ""
        val eraRestauracion = modo == Modo.Restaurar
        ponerTrabajando(false)
        this["archivo"] = ""

        // Tras varias contraseñas malas OpenSSH corta con «Disconnect received», antes de que llegue ningún dato de
        // rsync. Si corta en medio de la copia, en cambio, no es por la contraseña.
        val huellaDistinta = "Host key verification" in errorConexion || errorConexion.contains("host key", ignoreCase = true)
        val contrasenaMala = !conClave && (errorConexion.contains("auth", ignoreCase = true) || errorConexion.contains("password", ignoreCase = true) ||
            (sinDatos && "Disconnect received" in errorConexion))
        val rechazada = errorConexion.startsWith("respaldo-equipos:") || errorConexion.startsWith("PENDIENTE ")
        // «No such file or directory» al entrar a la carpeta de la persona: todavía no respaldó nunca (con la clave, la
        // puerta corta con ese mensaje porque la carpeta del celular no existe)
        val todosLosAvisos = avisos.joinToString("\n")
        val sinCarpeta = modo == Modo.Listar && ((codigo == 23 && "change_dir" in todosLosAvisos) ||
            (conClave && "No such file" in todosLosAvisos))
        when {
            cortado -> {
                ponerProgreso(-1, "")
                ponerEstado(textoCancelado())
            }
            modo == Modo.Listar && (codigo == 0 || sinCarpeta) -> terminoListado()
            eraRestauracion && (codigo == 0 || codigo == 23 || codigo == 24) -> {
                ponerProgreso(100, "")
                Plataforma.avisarArchivoNuevo(ORIGEN + restaurarCarpeta)   // que la galería vuelva a mirar
                if (codigo == 0)
                    ponerEstado("Restauración completada: $restaurados archivo(s) traído(s) al celular.", EXITO)
                else
                    ponerEstado("Terminó, pero algunos archivos no se pudieron traer (ver los avisos).", ERROR)
            }
            modo == Modo.Respaldar && codigo == 0 -> {
                ponerProgreso(100, "")
                ponerEstado(when {
                    simulando -> "Simulación completada: no se cambió nada."
                    sinSegundaCopia -> "Respaldo completado en el servidor (no se esperó la segunda copia, en la PC)."
                    else -> "Respaldo completado."
                }, EXITO)
                if (simulando) mostrarResumen() else anotarAnteriores()
            }
            modo == Modo.Respaldar && (codigo == 23 || codigo == 24) -> {
                if (!simulando) anotarAnteriores()
                // Archivos que no se pudieron leer o que desaparecieron durante la copia
                ponerProgreso(100, "")
                ponerEstado(if (simulando) "Simulación completada, pero algunos archivos no se podrían copiar (ver los avisos)."
                            else "Terminó, pero algunos archivos no se pudieron copiar (ver los avisos).", ERROR)
                if (simulando) mostrarResumen()
            }
            huellaDistinta -> {
                ponerProgreso(-1, "")
                ponerEstado("Del otro lado contestó un equipo que no es el servidor (la huella no coincide). No se mandó la " +
                    "contraseña. Si el servidor se reinstaló, hace falta una versión nueva del programa.", ERROR)
            }
            rechazada -> {
                ponerProgreso(-1, "")
                ponerEstado("El servidor no dejó hacer esto con la clave del celular (ver los avisos). Avisale a Sebastián.", ERROR)
            }
            contrasenaMala -> {
                ponerProgreso(-1, "")
                ponerEstado("Contraseña incorrecta, volvé a escribirla.", ERROR)
                emitir("enfocar", "contrasena")
            }
            else -> {
                ponerProgreso(-1, "")
                ponerEstado("rsync terminó con errores (código $codigo). Revisá la conexión con el servidor y volvé a intentarlo.", ERROR)
            }
        }
    }

    // Cuántos archivos pasaron a «anteriores» en este respaldo (los que se borraron o cambiaron en el celular)
    private fun anotarAnteriores() {
        anotar("")
        if (anterioresMovidos == 0) {
            anotar("No se borró ni se reemplazó nada del respaldo.")
            return
        }
        anotar("$anterioresMovidos archivo(s) que estaban en el respaldo y se borraron o cambiaron en el celular quedaron en " +
            "«anteriores» (${AnalisisRsync.carpetaAnteriores(celular())}/$versionNueva) por 30 días.")
    }

    private fun terminoListado() {
        opciones = AnalisisRsync.opcionesRestauracion(lineasListado, celular())
        lineasListado.clear()
        ponerProgreso(-1, "")
        limpiarAvisos()
        if (!opciones.hayRespaldo) ponerEstado("Todavía no hay un respaldo de «${celular()}» en el servidor.", ERROR)
        else ponerEstado("Elegí qué traer al celular.", EXITO)
        publicarRestauracion()
    }

    private fun mostrarResumen() {
        anotar("")
        anotar("Se copiarían ${resumen.archivosACopiar} archivo(s)" + (if (resumen.tamanoACopiar.isEmpty()) "" else " (${resumen.tamanoACopiar})."))
        if (resumen.borradosOmitidos) {
            // Con errores de lectura, rsync no borra nada: la lista de abajo no sería la de una copia sin errores
            anotar("No se sabe qué se borraría: por los errores de lectura, rsync no evaluó los borrados.")
        } else if (resumen.archivosABorrar == 0) {
            anotar("No se borraría ningún archivo del respaldo.")
        } else {
            anotar("Se borrarían ${resumen.archivosABorrar} archivo(s) del respaldo:")
            for (ruta in resumen.primerosABorrar) anotar("  $ruta")
            if (resumen.archivosABorrar > resumen.primerosABorrar.size)
                anotar("  …y ${resumen.archivosABorrar - resumen.primerosABorrar.size} más.")
        }
    }

    // Después de un respaldo (completo o con algunos archivos que no se pudieron leer): se guarda la fecha y se programa
    // el recordatorio para dentro de DIAS_RECORDATORIO días
    private fun anotarRespaldoHecho() {
        val ahora = System.currentTimeMillis()
        Ajustes.poner(Ajustes.RESPALDO_ULTIMO, ahora)
        Recordatorio.programar(Plataforma.contexto, ahora, DIAS_RECORDATORIO)
        publicarUltimo()
    }

    /** «Último respaldo: hace 3 días» (o nunca). Se vuelve a calcular al abrir la página. */
    fun publicarUltimo() {
        val ultimo = Ajustes.numero(Ajustes.RESPALDO_ULTIMO)
        this["ultimoRespaldo"] = if (ultimo <= 0) "Todavía no hiciste ningún respaldo desde esta app." else {
            // Como QDateTime::daysTo: días de calendario, no de 24 horas
            val zona = java.time.ZoneId.systemDefault()
            val dia = java.time.Instant.ofEpochMilli(ultimo).atZone(zona).toLocalDate()
            when (val dias = java.time.temporal.ChronoUnit.DAYS.between(dia, java.time.LocalDate.now(zona))) {
                0L -> "Último respaldo: hoy."
                1L -> "Último respaldo: ayer."
                else -> "Último respaldo: hace $dias días."
            }
        }
    }
}
