// «Minecraft» (solo Sebastián): lo mismo que el Panel de Minecraft del Manager de Linux, pero desde el celular, y además
// prender y apagar la PC.
//
// Todo pasa por el servidor con la clave limitada de la sección Servidor (tiene que estar activada y autorizada):
// acciones-servidor.sh acepta «pc-estado», «pc-prender» (Wake-on-LAN desde la red de casa, así anda aunque el celular
// esté afuera), «pc-apagar» (solo si la prendió un WOL y nadie la usa) y «minecraft <base64>», que corre
// Logica/Minecraft.sh de Arch-Linux-Manager en la PC. Los eventos que vuelven son los mismos que lee la ventana de Linux
// (SERVIDOR, PLUGIN, ETAPA, LINEA, JUGADORES…).
//
// Propiedades: activo, pc (EstadoPc), pcApagable, servidores, cargando, ocupado, accionActual, cancelable, estado,
// tipoEstado, progreso, avisos, consolaDe, consola (Consola), jugadores, conectados, enviando, plugins, pluginsDe,
// buscandoPlugins, pluginsNuevos. Señales: lineaConsola, consolaVaciada.
package com.sebastian.androidmanager.logica

import com.sebastian.androidmanager.base.Objeto
import com.sebastian.androidmanager.base.Temporizador
import com.sebastian.androidmanager.base.despues
import com.sebastian.androidmanager.logica.ComandoServidor.Resultado
import com.sebastian.androidmanager.nucleo.AnalisisMinecraft

class Minecraft(private val herramientas: Herramientas, private val servidor: Servidor) : Objeto("Minecraft") {
    companion object {
        private const val MAX_AVISOS = 60
        // EstadoPc
        const val PC_SIN_SABER = 0
        const val PC_CONSULTANDO = 1
        const val PC_APAGADA = 2
        const val PC_ENCENDIDA = 3
        const val PC_PRENDIENDO = 4
        const val PC_APAGANDO = 5
        // Consola
        const val CONSOLA_NADA = 0
        const val CONSOLA_APAGADO = 1
        const val CONSOLA_SOLO_LECTURA = 2
        const val CONSOLA_COMANDOS = 3
    }

    private fun comando(etiqueta: String) = ComandoServidor(herramientas, servidor::archivoClave, etiqueta)
    private val accion = comando("mc-accion")         // una a la vez: prender/apagar la PC, iniciar, Paper, plugins…
    private val consulta = comando("mc-consulta")     // estado de la PC y lista de servidores
    private val registro = comando("mc-registro")     // consola en vivo (tail -F en la PC)
    private val conectadosProc = comando("mc-jugadores")
    private val envio = comando("mc-envio")           // comandos para la consola
    private val buscador = comando("mc-plugins")      // plugins (consulta Modrinth en la PC)
    private val temporizadorJugadores = Temporizador(10_000, repetir = true) { consultarJugadores() }
    private val temporizadorPc = Temporizador(25_000) { consultarPc() }

    private val pc get() = entero("pc")
    private val consolaDe get() = texto("consolaDe")
    private val consola get() = entero("consola")
    private var servidoresNuevos = mutableListOf<Map<String, Any?>>()
    private var accionEsPc = false
    private var mensajeFinal = ""
    private val avisos = mutableListOf<String>()
    private var pluginsNuevosLista = mutableListOf<Map<String, Any?>>()

    val activo get() = servidor.activado

    init {
        this["activo"] = activo
        this["pc"] = PC_SIN_SABER
        this["pcApagable"] = false
        this["servidores"] = emptyList<Map<String, Any?>>()
        this["cargando"] = false
        this["ocupado"] = false
        this["accionActual"] = ""
        this["cancelable"] = false
        ponerEstado("")
        this["avisos"] = ""
        this["consolaDe"] = ""
        this["consola"] = CONSOLA_NADA
        this["jugadores"] = ""
        this["conectados"] = 0
        this["enviando"] = false
        this["plugins"] = emptyList<Map<String, Any?>>()
        this["pluginsDe"] = ""
        this["buscandoPlugins"] = false
        this["pluginsNuevos"] = 0

        servidor.alCambiarActivado = { this["activo"] = activo }

        accion.alLinea = ::lineaAccion
        accion.alTerminar = ::terminoAccion

        consulta.alLinea = ::lineaConsulta
        consulta.alTerminar = { resultado, codigo ->
            val eraPc = consulta.pedido == "pc-estado"
            this["cargando"] = false
            if (resultado != Resultado.Bien) {
                if (resultado != Resultado.Cancelado) {
                    ponerEstado(if (eraPc || pc != PC_ENCENDIDA) ComandoServidor.explicar(resultado, codigo) else "La PC está apagada o no contesta.", 2)
                    if (eraPc && pc == PC_CONSULTANDO) ponerPc(PC_SIN_SABER, false)
                }
            } else if (eraPc) {
                if (pc == PC_ENCENDIDA) consultarServidores()
            } else {
                this["servidores"] = servidoresNuevos.toList()
                // Si el que se mira se prendió o se apagó, la consola vuelve a empezar (cambia si acepta comandos)
                if (consolaDe.isNotEmpty() && consola != CONSOLA_NADA &&
                    encendido(consolaDe) != (consola == CONSOLA_COMANDOS || consola == CONSOLA_SOLO_LECTURA))
                    verConsola(consolaDe)
            }
        }

        registro.alLinea = ::lineaRegistro
        registro.alTerminar = { resultado, _ ->
            if (resultado != Resultado.Cancelado && consolaDe.isNotEmpty()) {
                // Se cortó solo (no lo cancelamos): se vuelve a conectar en unos segundos
                emitir("lineaConsola", "— se cortó la conexión con la consola; reintentando… —")
                val este = consolaDe
                despues(5000) {
                    if (consolaDe == este && !registro.ocupado) registro.iniciar(pedido(listOf("registro", este)))
                }
            } else if (consolaDe.isNotEmpty()) {
                // Se canceló para mirar otro: arranca el nuevo
                registro.iniciar(pedido(listOf("registro", consolaDe)))
            }
        }

        conectadosProc.alLinea = { linea ->
            val (palabra, resto) = AnalisisMinecraft.partir(linea)
            if (palabra == "AVISO") {
                this["jugadores"] = resto
            } else if (palabra == "JUGADORES") {
                AnalisisMinecraft.jugadores(resto)?.let { (n, texto) ->
                    this["conectados"] = n
                    this["jugadores"] = texto
                }
            }
        }

        envio.alLinea = { linea ->
            val (palabra, resto) = AnalisisMinecraft.partir(linea)
            if (palabra == "ERROR") ponerEstado(resto, 2)
        }
        envio.alTerminar = { resultado, codigo ->
            if (resultado != Resultado.Bien && resultado != Resultado.Fallo)
                ponerEstado(ComandoServidor.explicar(resultado, codigo), 2)
            this["enviando"] = false
        }

        buscador.alLinea = { linea ->
            val (palabra, resto) = AnalisisMinecraft.partir(linea)
            if (palabra == "PLUGIN") AnalisisMinecraft.plugin(resto)?.let { pluginsNuevosLista += it }
        }
        buscador.alTerminar = { resultado, codigo ->
            this["plugins"] = pluginsNuevosLista.toList()
            this["pluginsNuevos"] = pluginsNuevosLista.count { it["estado"] == "NUEVA" }
            this["buscandoPlugins"] = false
            if (resultado != Resultado.Bien && resultado != Resultado.Cancelado)
                ponerEstado(ComandoServidor.explicar(resultado, codigo), 2)
        }
    }

    /** «Amigos/26.1.2/SMP-1» → «SMP-1 (Amigos)». */
    fun etiqueta(servidor: String) = AnalisisMinecraft.etiqueta(servidor)

    fun encendido(nombre: String): Boolean =
        (propiedades["servidores"] as? List<*>)?.filterIsInstance<Map<*, *>>()?.firstOrNull { it["nombre"] == nombre }?.get("encendido") == true

    private fun pedido(argumentos: List<String>) = AnalisisMinecraft.pedido(argumentos)

    // --- PC ---

    /** Y, si está prendida, los servidores. */
    fun consultarPc() {
        if (!activo || consulta.ocupado || accion.ocupado) return
        ponerPc(PC_CONSULTANDO, bool("pcApagable"))
        this["cargando"] = true
        consulta.iniciar("pc-estado")
    }

    fun prenderPc() {
        if (!activo || accion.ocupado) return
        ponerPc(PC_PRENDIENDO, false)
        ejecutar("pc-prender", "Prendiendo la PC (tarda alrededor de medio minuto)…", esPc = true)
    }

    fun apagarPc() {
        if (!activo || accion.ocupado) return
        ejecutar("pc-apagar", "Apagando la PC…", esPc = true)
    }

    private fun ponerPc(estado: Int, apagable: Boolean) {
        this["pc"] = estado
        this["pcApagable"] = apagable
        if (estado == PC_APAGADA) this["servidores"] = emptyList<Map<String, Any?>>()
    }

    // --- Servidores ---

    fun consultarServidores() {
        if (!activo || consulta.ocupado) return
        servidoresNuevos = mutableListOf()
        this["cargando"] = true
        consulta.iniciar(pedido(listOf("servidores")))
    }

    private fun lineaConsulta(linea: String) {
        val (palabra, resto) = AnalisisMinecraft.partir(linea)
        when (palabra) {
            "PC" -> ponerPc(if (resto == "ENCENDIDA") PC_ENCENDIDA else PC_APAGADA, false)
            "APAGABLE" -> this["pcApagable"] = resto == "si"
            "SERVIDOR" -> {
                // SERVIDOR estado<tab>nombre<tab>tipo<tab>versión<tab>tamaño<tab>último uso<tab>RAM<tab>jar
                val leido = AnalisisMinecraft.servidor(resto) ?: return
                servidoresNuevos += leido
                if (pc != PC_ENCENDIDA) ponerPc(PC_ENCENDIDA, bool("pcApagable"))
            }
            "ERROR" -> {
                ponerEstado(resto, 2)
                if ("apagada" in resto) ponerPc(PC_APAGADA, false)
            }
        }
    }

    fun iniciar(servidor: String) = ejecutarMinecraft(listOf("iniciar", servidor), "Iniciando ${etiqueta(servidor)}…")

    /** «segundos» > 0: avisa en el chat y espera. */
    fun detener(servidor: String, segundos: Int) {
        this["cancelable"] = segundos > 0
        ejecutarMinecraft(listOf("detener", servidor, segundos.coerceIn(0, 999).toString()), "Deteniendo ${etiqueta(servidor)}…")
    }

    fun reiniciar(servidor: String, segundos: Int) {
        this["cancelable"] = segundos > 0
        ejecutarMinecraft(listOf("reiniciar", servidor, segundos.coerceIn(0, 999).toString()), "Reiniciando ${etiqueta(servidor)}…")
    }

    fun actualizarPaper(servidores: List<String>) {
        if (servidores.isEmpty()) return
        ejecutarMinecraft(listOf("paper") + servidores, "Actualizando Paper…")
    }

    fun cambiarRam(servidor: String, gb: Int) =
        ejecutarMinecraft(listOf("ram", servidor, "${gb.coerceIn(1, 24)}G"), "Cambiando la RAM…")

    fun reiniciarMundo(servidor: String) =
        ejecutarMinecraft(listOf("reiniciar-mundo", servidor), "Reiniciando el mundo de ${etiqueta(servidor)}…")

    fun consultarPlugins(servidor: String) {
        if (!activo || servidor.isEmpty()) return
        if (buscador.ocupado) buscador.cancelar()
        this["pluginsDe"] = servidor
        pluginsNuevosLista = mutableListOf()
        this["plugins"] = emptyList<Map<String, Any?>>()
        this["pluginsNuevos"] = 0
        // Si estaba buscando los de otro, espera a que termine de cancelarse
        if (buscador.ocupado) {
            despues(300) { if (texto("pluginsDe") == servidor) consultarPlugins(servidor) }
            return
        }
        this["buscandoPlugins"] = true
        buscador.iniciar(pedido(listOf("plugins", servidor)))
    }

    fun actualizarPlugins(servidor: String) =
        ejecutarMinecraft(listOf("plugins-actualizar", servidor), "Actualizando plugins de ${etiqueta(servidor)}…")

    fun instalarPlugin(texto: String, servidores: List<String>) {
        val limpio = texto.trim()
        if (limpio.isEmpty() || servidores.isEmpty()) return
        ejecutarMinecraft(listOf("plugin", limpio) + servidores, "Instalando «$limpio»…")
    }

    private fun ejecutarMinecraft(argumentos: List<String>, texto: String) {
        if (argumentos.any { '\n' in it || '\r' in it }) {
            this["cancelable"] = false
            return
        }
        ejecutar(pedido(argumentos), texto)
    }

    private fun ejecutar(pedido: String, texto: String, esPc: Boolean = false) {
        if (!activo || accion.ocupado) {
            this["cancelable"] = false
            return
        }
        accionEsPc = esPc
        this["accionActual"] = AnalisisMinecraft.accionDe(pedido)
        mensajeFinal = ""
        ponerEstado(texto)
        accion.iniciar(pedido)
        this["ocupado"] = true
    }

    private fun publicarAvisos() {
        while (avisos.size > MAX_AVISOS) avisos.removeAt(0)
        this["avisos"] = avisos.joinToString("\n")
    }

    private fun lineaAccion(linea: String) {
        if (linea.isEmpty()) return
        val (palabra, resto) = AnalisisMinecraft.partir(linea)
        when (palabra) {
            "ETAPA" -> ponerEstado("$resto…")
            "ESPERA" -> ponerEstado(texto("estado"), 0, (resto.trim().toIntOrNull() ?: 0) * 100 / 120)   // detener: hasta 2 minutos guardando
            "AVISO" -> avisos += resto
            "LISTO", "ERROR" -> mensajeFinal = resto
            "LATIDO" -> return
            else -> {
                // prender-pc.sh y apagar-pc.sh contestan en texto común
                avisos += linea.trim()
                mensajeFinal = linea.trim().replace(Regex("^-\\s*"), "")
                ponerEstado(mensajeFinal)
            }
        }
        publicarAvisos()
    }

    private fun terminoAccion(resultado: Resultado, codigo: Int) {
        val eraCancelable = bool("cancelable")
        val hecha = accion.pedido
        when {
            resultado == Resultado.Cancelado ->
                ponerEstado(if (eraCancelable) "Cancelado: el servidor sigue prendido (se avisó en el chat)." else "Cancelado.")
            resultado == Resultado.Bien -> ponerEstado(mensajeFinal.ifEmpty { "Listo." }, 1)
            resultado == Resultado.Fallo && mensajeFinal.isNotEmpty() -> ponerEstado(mensajeFinal, 2)
            else -> ponerEstado(ComandoServidor.explicar(resultado, codigo), 2)
        }
        if (mensajeFinal.isNotEmpty() && resultado != Resultado.Cancelado) {
            avisos += mensajeFinal
            publicarAvisos()
        }
        this["accionActual"] = ""
        this["cancelable"] = false
        this["ocupado"] = false

        if (accionEsPc) {
            if (hecha == "pc-prender" && resultado == Resultado.Bien) {
                ponerPc(PC_ENCENDIDA, "ya estaba" !in mensajeFinal)
                consultarPc()
            } else if (hecha == "pc-apagar" && resultado == Resultado.Bien) {
                ponerPc(PC_APAGANDO, false)
                temporizadorPc.empezar(25_000)
            } else {
                consultarPc()
            }
            return
        }
        // El servidor tarda unos segundos en arrancar java: la lista se actualiza ahora y después
        consultarServidores()
        despues(8000) { consultarServidores() }
        val que = AnalisisMinecraft.accionDe(hecha)
        if ((que == "plugins-actualizar" || que == "plugin") && texto("pluginsDe").isNotEmpty())
            consultarPlugins(texto("pluginsDe"))
    }

    fun cancelar() = accion.cancelar()

    fun limpiarAvisos() {
        avisos.clear()
        publicarAvisos()
    }

    // --- Consola ---

    fun verConsola(servidor: String) {
        if (!activo) return
        this["consolaDe"] = servidor
        this["consola"] = CONSOLA_NADA
        this["conectados"] = 0
        this["jugadores"] = if (encendido(servidor)) "Consultando quién está conectado…" else "Apagado: se ve lo último que registró."
        emitir("consolaVaciada")
        if (registro.ocupado) registro.cancelar()      // al terminar de cancelarse arranca el de este (ver arriba)
        else registro.iniciar(pedido(listOf("registro", servidor)))
        consultarJugadores()
        temporizadorJugadores.empezar()
    }

    fun dejarConsola() {
        this["consolaDe"] = ""
        this["consola"] = CONSOLA_NADA
        temporizadorJugadores.parar()
        registro.cancelar()
        conectadosProc.cancelar()
    }

    private fun lineaRegistro(linea: String) {
        val (palabra, resto) = AnalisisMinecraft.partir(linea)
        when (palabra) {
            "LINEA" -> emitir("lineaConsola", resto)
            "CONSOLA" -> this["consola"] = when (resto) {
                "COMANDOS" -> CONSOLA_COMANDOS
                "SOLO_LECTURA" -> CONSOLA_SOLO_LECTURA
                else -> CONSOLA_APAGADO
            }
            "ERROR" -> emitir("lineaConsola", resto)
        }
    }

    private fun consultarJugadores() {
        if (consolaDe.isEmpty() || !encendido(consolaDe) || conectadosProc.ocupado) return
        conectadosProc.iniciar(pedido(listOf("jugadores", consolaDe)))
    }

    fun enviarComando(texto: String) {
        val limpio = texto.trim()
        if (limpio.isEmpty() || envio.ocupado || consola != CONSOLA_COMANDOS || '\n' in limpio) return
        this["enviando"] = true
        envio.iniciar(pedido(listOf("comando", consolaDe, limpio)))
    }

    private fun ponerEstado(texto: String, tipo: Int = 0, progreso: Int = -1) {
        this["estado"] = texto
        this["tipoEstado"] = tipo
        this["progreso"] = progreso
    }

    /** Al cerrar la app (o al salir con «Cancelar y salir»). */
    fun cancelarTodo() {
        temporizadorJugadores.parar()
        temporizadorPc.parar()
        this["consolaDe"] = ""
        for (c in listOf(accion, consulta, registro, conectadosProc, envio, buscador)) c.matar()
    }
}
