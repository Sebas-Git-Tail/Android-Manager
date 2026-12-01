package com.sebastian.androidmanager

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Un servidor de Minecraft de la PC (PaginaServidorMinecraft.qml): iniciar, detener y reiniciar (avisando en
 * el chat si hay gente), su consola en vivo con comandos, sus plugins y «Más» (RAM, Paper, reiniciar mundo).
 */
@Composable
fun PaginaServidorMinecraft(nombre: String) {
    val c = colores
    val m = Qt.minecraft
    val etiqueta = Estado.etiquetas[nombre] ?: nombre.substringAfterLast('/')
    val datos = m.lista("servidores").firstOrNull { it["nombre"] == nombre }
    val encendido = datos?.get("encendido") == true
    val ocupado = m.bool("ocupado")
    // Minecraft.consola: 0 nada, 1 apagado, 2 solo lectura, 3 acepta comandos
    val miConsola = m.texto("consolaDe") == nombre
    val comandos = miConsola && m.entero("consola") == 3
    var pestana by remember { mutableStateOf(0) }
    var reinicio by remember { mutableStateOf(false) }     // el diálogo es para reiniciar (si no, detener)
    var dialogo by remember { mutableStateOf("") }         // "aviso", "confirmar", "paper", "mundo"
    var comando by remember { mutableStateOf("") }
    var plugin by remember { mutableStateOf("") }

    DisposableEffect(nombre) {
        Estado.lineasConsola.clear()
        m.llamar("verConsola", nombre)
        if (nombre !in Estado.etiquetas)
            m.llamar("etiqueta", nombre) { (it as? String)?.let { e -> Estado.etiquetas[nombre] = e } }
        onDispose { m.llamar("dejarConsola") }
    }

    fun pedirDetener(esReinicio: Boolean) {
        reinicio = esReinicio
        dialogo = if (m.entero("conectados") > 0 && comandos) "aviso" else "confirmar"
    }
    fun detenerOReiniciar(segundos: Int) {
        m.llamar(if (reinicio) "reiniciar" else "detener", nombre, segundos)
    }
    fun enviar() {
        if (comandos && !m.bool("enviando") && comando.isNotBlank()) {
            m.llamar("enviarComando", comando)
            comando = ""
        }
    }

    Hoja {
        // ── Estado y botones ──
        Seccion(if (encendido) "Encendido" else "Apagado") {
            if (datos != null)
                Text("${datos["tipo"] ?: ""} ${datos["version"] ?: ""} · mundo ${datos["mundo"] ?: ""} · hasta ${datos["ram"] ?: ""} de RAM · último uso ${datos["ultimo"] ?: ""}",
                    color = c.tintaSecundaria)
            FilaCentrada {
                Boton("Iniciar", Modifier.weight(1f), habilitado = !ocupado && !encendido && datos != null) { m.llamar("iniciar", nombre) }
                BotonPlano("Detener", Modifier.weight(1f), color = c.rojo, habilitado = !ocupado && encendido) { pedirDetener(false) }
                BotonPlano("Reiniciar", Modifier.weight(1f), habilitado = !ocupado && encendido) { pedirDetener(true) }
            }
        }

        Segmentos(listOf("Consola", "Plugins", "Más"), pestana) { i ->
            pestana = i
            if (i == 1 && m.texto("pluginsDe") != nombre)
                m.llamar("consultarPlugins", nombre)
        }

        when (pestana) {
            0 -> Consola(miConsola, comandos, comando, { comando = it }, ::enviar)
            1 -> Plugins(nombre, encendido, plugin) { plugin = it }
            else -> Mas(nombre, datos, encendido) { dialogo = it }
        }

        // ── Cómo va ──
        if (ocupado && m.bool("cancelable"))
            BotonPlano("Cancelar (no apagar)", Modifier.fillMaxWidth()) { m.llamar("cancelar") }
        TarjetaEstado(m.texto("estado"), m.entero("tipoEstado"), ocupado, m.entero("progreso", -1))
        if (m.texto("avisos").isNotEmpty())
            CajaSalida(m.texto("avisos"))
    }

    // ── Diálogos ──
    val pregunta = if (reinicio) "¿Reiniciar $etiqueta?" else "¿Detener $etiqueta?"
    when (dialogo) {
        "aviso" -> {
            val conectados = m.entero("conectados")
            Dialogo(pregunta,
                (if (conectados == 1) "Hay 1 jugador conectado." else "Hay $conectados jugadores conectados.") +
                    " Con el aviso, el chat cuenta un minuto y se puede cancelar mientras tanto.",
                aceptar = "Avisar 1 min", cancelar = "Cancelar",
                alAceptar = { dialogo = ""; detenerOReiniciar(60) }, alCancelar = { dialogo = "" },
                otro = "Ya" to { dialogo = ""; detenerOReiniciar(0) })
        }
        "confirmar" -> Dialogo(pregunta,
            if (reinicio) "Se detiene guardando los mundos y se vuelve a prender." else "Se apaga guardando los mundos (los jugadores se desconectan).",
            aceptar = if (reinicio) "Reiniciar" else "Detener",
            alAceptar = { dialogo = ""; detenerOReiniciar(0) }, alCancelar = { dialogo = "" })
        "paper" -> Dialogo("¿Actualizar Paper?",
            "Se baja la última compilación estable de Paper ${datos?.get("version") ?: ""}. El jar anterior queda en Respaldos.",
            aceptar = "Actualizar", alAceptar = { dialogo = ""; m.llamar("actualizarPaper", listOf(nombre)) }, alCancelar = { dialogo = "" })
        "mundo" -> Dialogo("¿Reiniciar el mundo?",
            "El mundo de $etiqueta (con el Nether y el End) se guarda comprimido en Respaldos y se borra: al iniciarlo se genera uno nuevo.",
            aceptar = "Reiniciar mundo", colorAceptar = c.rojo,
            alAceptar = { dialogo = ""; m.llamar("reiniciarMundo", nombre) }, alCancelar = { dialogo = "" })
    }
}

@Composable
private fun Consola(miConsola: Boolean, comandos: Boolean, comando: String, alCambiar: (String) -> Unit, enviar: () -> Unit) {
    val c = colores
    val m = Qt.minecraft
    val lineas = Estado.lineasConsola
    val lista = rememberLazyListState()
    val alto = (LocalConfiguration.current.screenHeightDp * 0.45f).coerceAtLeast(260f)

    // Si estaba mirando lo último, sigue lo nuevo
    LaunchedEffect(lineas.size) {
        if (lineas.isEmpty()) return@LaunchedEffect
        val ultimaVisible = lista.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        if (ultimaVisible >= lineas.size - 3 || ultimaVisible < 0)
            lista.scrollToItem(lineas.size - 1)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (miConsola && m.texto("jugadores").isNotEmpty())
            Text(m.texto("jugadores"), color = c.tinta)
        Box(
            Modifier.fillMaxWidth().height(alto.dp).clip(RoundedCornerShape(12.dp)).background(c.superficie)
                .border(1.dp, c.borde, RoundedCornerShape(12.dp)),
        ) {
            LazyColumn(Modifier.fillMaxSize().padding(8.dp), state = lista) {
                itemsIndexed(lineas) { _, linea ->
                    Text(linea, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = c.tinta, lineHeight = 14.sp)
                }
            }
            if (lineas.isEmpty())
                Text("Sin registro todavía", Modifier.align(Alignment.Center), color = c.tintaApagada)
        }
        // Comandos frecuentes: completan el campo (no se mandan solos)
        if (comandos)
            Fila {
                listOf("list", "save-all", "time set day", "weather clear", "say ").forEach { frecuente ->
                    Chip(frecuente.trim(), false) { alCambiar(frecuente) }
                }
            }
        FilaCentrada {
            Campo(comando, alCambiar,
                when {
                    comandos -> "Comando (ej. say hola)"
                    miConsola && m.entero("consola") == 2 -> "Se prendió sin consola compartida: reinicialo para mandarle comandos"
                    else -> "Apagado: no recibe comandos"
                },
                Modifier.weight(1f), TipoCampo.Comando, habilitado = comandos, accion = ImeAction.Send, alAceptar = enviar)
            Boton("Enviar", habilitado = comandos && !m.bool("enviando") && comando.isNotBlank()) { enviar() }
        }
    }
}

@Composable
private fun Plugins(nombre: String, encendido: Boolean, plugin: String, alCambiar: (String) -> Unit) {
    val c = colores
    val m = Qt.minecraft
    val buscando = m.bool("buscandoPlugins")
    val nuevos = m.entero("pluginsNuevos")
    val mios = m.texto("pluginsDe") == nombre
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FilaCentrada {
            Text(if (buscando) "Consultando Modrinth…" else if (nuevos > 0) "$nuevos con versión nueva" else "Se reconocen en Modrinth",
                Modifier.weight(1f), color = c.tintaSecundaria)
            BotonPlano("Buscar", habilitado = !buscando) { m.llamar("consultarPlugins", nombre) }
        }
        if (mios)
            m.lista("plugins").forEach { p ->
                val estado = p["estado"] as? String ?: ""
                val version = p["version"] as? String ?: ""
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(c.superficie)
                        .border(1.dp, c.borde, RoundedCornerShape(10.dp)).padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(p["nombre"] as? String ?: "", color = c.tinta, maxLines = 1)
                    Text(
                        when (estado) {
                            "NUEVA" -> "$version → ${p["nueva"] ?: ""}"
                            "AL_DIA" -> "$version · al día"
                            "SIN_VERSION" -> "$version · sin versión para esta versión de Minecraft"
                            else -> "$version · no está en Modrinth"
                        },
                        fontSize = 12.sp,
                        color = when (estado) { "NUEVA" -> c.naranja; "AL_DIA" -> c.verde; else -> c.tintaSecundaria },
                    )
                }
            }
        if (!buscando && mios && m.lista("plugins").isEmpty())
            Text("No tiene plugins.", color = c.tintaApagada)
        if (nuevos > 0 && mios)
            Boton(if (encendido) "Detenelo para actualizar los plugins" else "Actualizar $nuevos plugin(s)", Modifier.fillMaxWidth(),
                habilitado = !encendido && !m.bool("ocupado") && !buscando) { m.llamar("actualizarPlugins", nombre) }
        FilaCentrada {
            Campo(plugin, alCambiar, "Plugin nuevo (nombre en Modrinth o URL)", Modifier.weight(1f), TipoCampo.Nombre)
            Boton("Instalar", habilitado = !m.bool("ocupado") && plugin.isNotBlank()) {
                m.llamar("instalarPlugin", plugin, listOf(nombre))
                alCambiar("")
            }
        }
    }
}

@Composable
private fun Mas(nombre: String, datos: Map<String, Any?>?, encendido: Boolean, preguntar: (String) -> Unit) {
    val c = colores
    val m = Qt.minecraft
    val ocupado = m.bool("ocupado")
    val ramActual = (datos?.get("ram") as? String)?.filter { it.isDigit() }?.toIntOrNull() ?: 8
    var ram by remember(ramActual) { mutableStateOf(ramActual) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Seccion("Memoria máxima") {
            FilaCentrada {
                OutlinedButton({ if (ram > 1) ram-- }, enabled = ram > 1) { Text("−") }
                Text("$ram GB", Modifier.width(64.dp), textAlign = TextAlign.Center, fontSize = 16.sp, color = c.tinta)
                OutlinedButton({ if (ram < 24) ram++ }, enabled = ram < 24) { Text("+") }
                androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                Boton("Guardar", habilitado = !ocupado && datos != null && "${ram}G" != datos["ram"]) { m.llamar("cambiarRam", nombre, ram) }
            }
            Text("Se usa la próxima vez que se inicie.", fontSize = 12.sp, color = c.tintaSecundaria)
        }
        Boton("Actualizar Paper", Modifier.fillMaxWidth(), habilitado = !ocupado && !encendido) { preguntar("paper") }
        BotonPlano("Reiniciar mundo…", Modifier.fillMaxWidth(), color = c.rojo, habilitado = !ocupado && !encendido) { preguntar("mundo") }
        Nota("«Abrir carpeta» y «Jugar con Prism» están en el Manager de la PC.")
    }
}
