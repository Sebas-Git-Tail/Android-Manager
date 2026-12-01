package com.sebastian.androidmanager

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Lo que se marcó y qué grupos están abiertos: sigue igual al entrar a un servidor y volver. */
object EstadoMinecraft {
    val marcados = mutableStateMapOf<String, Boolean>()      // ruta → marcado
    val abiertos = mutableStateMapOf<String, Boolean>()      // grupo → abierto (si no está, se decide solo)

    /** Al abrir la página desde el menú: empieza de cero y consulta la PC. */
    fun alAbrir() {
        marcados.clear()
        abiertos.clear()
        if (Qt.minecraft.bool("activo"))
            Qt.minecraft.llamar("consultarPc")
    }
}

/**
 * «Minecraft» (PaginaMinecraft.qml, solo Sebastián): prender y apagar la PC, y sus servidores de Minecraft.
 * Tocar un servidor abre su página (consola, plugins, RAM…).
 */
@Composable
fun PaginaMinecraft() {
    val c = colores
    val m = Qt.minecraft
    val pc = m.entero("pc")        // 0 sin saber, 1 consultando, 2 apagada, 3 encendida, 4 prendiendo, 5 apagando
    val ocupado = m.bool("ocupado")
    val servidores = m.lista("servidores")
    val marcados = servidores.map { it["nombre"] as? String ?: "" }.filter { EstadoMinecraft.marcados[it] == true }
    var preguntarApagar by remember { mutableStateOf(false) }
    var preguntarPaper by remember { mutableStateOf(false) }
    var plugin by remember { mutableStateOf("") }

    // Etiqueta de cada servidor («26.1.2 SMP-1 (Amigos)»), para los títulos y los diálogos
    LaunchedEffect(servidores) {
        servidores.mapNotNull { it["nombre"] as? String }.filter { it !in Estado.etiquetas }.forEach { n ->
            m.llamar("etiqueta", n) { (it as? String)?.let { e -> Estado.etiquetas[n] = e } }
        }
    }

    fun grupoAbierto(grupo: String) =
        EstadoMinecraft.abiertos[grupo] ?: servidores.any { it["grupo"] == grupo && it["encendido"] == true }

    Hoja {
        // ── Sin la sección Servidor no se puede ──
        if (!m.bool("activo"))
            Recuadro(c.naranjaSuave) {
                Text("Esta sección usa la clave de la sección Servidor. Activala primero (dejá apretado el logo del menú) y autorizá la clave del celular en el servidor.",
                    color = c.tinta)
            }
        else {
            // ── La PC ──
            Seccion("PC") {
                FilaCentrada(espacio = 10.dp) {
                    Icono(R.drawable.ic_punto, when (pc) { 3 -> c.verde; 2 -> c.tintaApagada; else -> c.naranja })
                    Text(listOf("Sin saber", "Consultando…", "Apagada", "Encendida", "Prendiendo…", "Apagándose…").getOrElse(pc) { "" },
                        Modifier.weight(1f), fontSize = 16.sp, color = c.tinta)
                    BotonPlano("Actualizar", habilitado = !ocupado && !m.bool("cargando")) { m.llamar("consultarPc") }
                }
                if (pc == 3 && !m.bool("pcApagable"))
                    Text("Desde acá solo se apaga si se prendió desde la app (o Claude) en este arranque y nadie la está usando.",
                        fontSize = 13.sp, color = c.tintaSecundaria)
                if (pc == 0 || pc == 2 || pc == 4)
                    Boton("Prender", Modifier.fillMaxWidth(), habilitado = !ocupado) { m.llamar("prenderPc") }
                if (pc == 3)
                    BotonPlano("Apagar", Modifier.fillMaxWidth(), color = c.rojo, habilitado = !ocupado && m.bool("pcApagable")) {
                        preguntarApagar = true
                    }
            }

            // ── Servidores ──
            if (pc == 3)
                Seccion(if (m.bool("cargando") && servidores.isEmpty()) "Servidores (cargando…)" else "Servidores") {
                    if (servidores.isNotEmpty())
                        Text("Tocá un grupo para desplegarlo y un servidor para ver su consola, sus plugins y más. Marcá los que van a recibir Paper nuevo o un plugin.",
                            fontSize = 13.sp, color = c.tintaSecundaria)
                    // En la PC van por grupo (Servidores/<grupo>/<versión>/<servidor>): la lista llega ordenada
                    servidores.forEachIndexed { i, s ->
                        val grupo = s["grupo"] as? String ?: ""
                        val primero = grupo.isNotEmpty() && (i == 0 || servidores[i - 1]["grupo"] != grupo)
                        if (primero) {
                            val delGrupo = servidores.filter { it["grupo"] == grupo }
                            EncabezadoGrupo(grupo, delGrupo, grupoAbierto(grupo), arriba = i > 0) {
                                EstadoMinecraft.abiertos[grupo] = !grupoAbierto(grupo)
                            }
                        }
                        if (grupo.isEmpty() || grupoAbierto(grupo))
                            FilaServidor(s, sangria = grupo.isNotEmpty())
                    }
                }

            // ── Varios a la vez ──
            if (pc == 3 && servidores.isNotEmpty())
                Seccion(if (marcados.isNotEmpty()) "Marcados: ${marcados.size}" else "Marcados: ninguno") {
                    Boton("Actualizar Paper de los marcados", Modifier.fillMaxWidth(), habilitado = !ocupado && marcados.isNotEmpty()) {
                        preguntarPaper = true
                    }
                    FilaCentrada {
                        Campo(plugin, { plugin = it }, "Plugin de Modrinth (ej. Chunky) o URL", Modifier.weight(1f), TipoCampo.Nombre)
                        Boton("Instalar", habilitado = !ocupado && marcados.isNotEmpty() && plugin.isNotBlank()) {
                            m.llamar("instalarPlugin", plugin, marcados)
                            plugin = ""
                        }
                    }
                }
        }

        // ── Cómo va ──
        if (ocupado && (m.bool("cancelable") || m.texto("accionActual") == "pc-prender"))
            BotonPlano(if (m.bool("cancelable")) "Cancelar (no apagar)" else "Dejar de esperar", Modifier.fillMaxWidth()) {
                m.llamar("cancelar")
            }
        TarjetaEstado(m.texto("estado"), m.entero("tipoEstado"), ocupado, m.entero("progreso", -1))
        if (m.texto("avisos").isNotEmpty())
            CajaSalida(m.texto("avisos")) {
                BotonPlano("Limpiar", Modifier.align(Alignment.End)) { m.llamar("limpiarAvisos") }
            }
    }

    if (preguntarApagar)
        Dialogo("¿Apagar la PC?",
            "Solo se apaga si no hay ningún servidor de Minecraft prendido, nadie la está usando (ni Steam ni máquinas virtuales). Si no, te dice por qué.",
            aceptar = "Apagar", alAceptar = { preguntarApagar = false; m.llamar("apagarPc") }, alCancelar = { preguntarApagar = false })
    if (preguntarPaper) {
        val etiquetas = servidores.filter { (it["nombre"] as? String) in marcados }.map { s ->
            Estado.etiquetas[s["nombre"] as? String ?: ""] ?: (s["titulo"] as? String ?: "")
        }
        Dialogo("¿Actualizar Paper?",
            "Se baja la última compilación estable de Paper (de la misma versión de Minecraft) para:\n\n" + etiquetas.joinToString("\n") +
                "\n\nLos encendidos no se tocan y el jar anterior queda en Respaldos.",
            aceptar = "Actualizar", alAceptar = { preguntarPaper = false; m.llamar("actualizarPaper", marcados) },
            alCancelar = { preguntarPaper = false })
    }
}

/** Encabezado de un grupo: tocarlo lo despliega o lo cierra; la casilla marca todos sus servidores. */
@Composable
private fun EncabezadoGrupo(grupo: String, delGrupo: List<Map<String, Any?>>, abierto: Boolean, arriba: Boolean, alTocar: () -> Unit) {
    val c = colores
    val nombres = delGrupo.map { it["nombre"] as? String ?: "" }
    val marcadosAca = nombres.count { EstadoMinecraft.marcados[it] == true }
    val encendidos = delGrupo.count { it["encendido"] == true }
    val giro by animateFloatAsState(if (abierto) 180f else 0f, label = "giro")
    Row(
        Modifier.fillMaxWidth().padding(top = if (arriba) 4.dp else 0.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = alTocar)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        TriStateCheckbox(
            when (marcadosAca) { 0 -> ToggleableState.Off; nombres.size -> ToggleableState.On; else -> ToggleableState.Indeterminate },
            { val todos = marcadosAca < nombres.size; nombres.forEach { EstadoMinecraft.marcados[it] = todos } },
        )
        Column(Modifier.weight(1f)) {
            Text(grupo, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.tinta, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${delGrupo.size}" + (if (delGrupo.size == 1) " servidor" else " servidores") +
                    (if (encendidos > 0) " · $encendidos" + (if (encendidos == 1) " encendido" else " encendidos") else ""),
                fontSize = 12.sp, color = if (encendidos > 0) c.verde else c.tintaSecundaria, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Icono(R.drawable.ic_desplegar, c.tintaApagada, Modifier.rotate(giro))
    }
}

@Composable
private fun FilaServidor(s: Map<String, Any?>, sangria: Boolean) {
    val c = colores
    val nombre = s["nombre"] as? String ?: ""
    val encendido = s["encendido"] == true
    Row(
        Modifier.fillMaxWidth().padding(start = if (sangria) 14.dp else 0.dp).clip(RoundedCornerShape(8.dp))
            .clickable { Estado.abrir(Pantalla.ServidorMinecraft(nombre)) }.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Checkbox(EstadoMinecraft.marcados[nombre] == true, { EstadoMinecraft.marcados[nombre] = it })
        Icono(R.drawable.ic_punto, if (encendido) c.verde else c.tintaApagada)
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Text((s["titulo"] as? String ?: "") + if (encendido) "  (encendido)" else "",
                fontWeight = if (encendido) FontWeight.SemiBold else FontWeight.Normal, color = c.tinta, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Text("${s["tipo"] ?: ""} ${s["version"] ?: ""} · mundo ${s["mundo"] ?: ""} · ${s["ram"] ?: ""} · ${s["ultimo"] ?: ""}",
                fontSize = 12.sp, color = c.tintaSecundaria, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icono(R.drawable.ic_siguiente, c.tintaApagada)
    }
}
