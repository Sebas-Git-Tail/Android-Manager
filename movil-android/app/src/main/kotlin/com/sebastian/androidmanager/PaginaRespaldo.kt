package com.sebastian.androidmanager

import com.sebastian.comun.ui.*
import com.sebastian.androidmanager.base.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * «Respaldo» (PaginaRespaldo.qml): a qué carpeta del servidor va, la contraseña (solo si el servidor la pide: desde la
 * 1.18.0 el celular entra con su propia clave) y el botón. Por --delete,
 * lo que se borró del celular también sale del respaldo (queda 30 días en «anteriores»): la primera vez (y
 * cada vez que cambia el destino) C++ pregunta si la carpeta es la correcta (Estado: ConfirmarDestino).
 * Abajo, «Restaurar»: traer al celular lo que hay en el servidor.
 */
@Composable
fun PaginaRespaldo() {
    val c = colores
    val r = Logica.respaldo
    val ocupada = r.bool("ocupada")
    val disponible = r.bool("disponible")
    val destino = r.texto("destino")
    val destinoRaid = r.texto("destinoRaid")
    var contrasena by remember { mutableStateOf("") }
    val focoPersona = remember { FocusRequester() }
    val focoCelular = remember { FocusRequester() }
    val focoContrasena = remember { FocusRequester() }
    var version by remember { mutableStateOf("") }     // "" = el respaldo actual
    var carpeta by remember { mutableStateOf("") }     // "" = todo
    var preguntarRestaurar by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        Senales.flujo.collect { s ->
            if (s.objeto != "Respaldo") return@collect
            when (s.nombre) {
                "contrasenaUsada" -> contrasena = ""
                "enfocar" -> {
                    if (s.texto() == "contrasena") contrasena = ""
                    runCatching {
                        when (s.texto()) {
                            "persona" -> focoPersona.requestFocus()
                            "celular" -> focoCelular.requestFocus()
                            "contrasena" -> focoContrasena.requestFocus()
                        }
                    }
                }
            }
        }
    }
    // Se volvió a mirar el servidor: que lo que se ve sea lo que se va a restaurar
    val listado = r.bool("listado")
    val versiones = r.lista("versiones")
    LaunchedEffect(listado, versiones) {
        version = ""
        carpeta = ""
    }

    Hoja {
        // ── Qué hace ──
        Recuadro(c.azulSuave) {
            // Al RAID de la PC de Sebastián y al servidor (desde la 1.17.0; el orden, en nucleo/PasosRespaldo)
            Text("Copia el almacenamiento interno primero al RAID de la PC de Sebastián y después al servidor" +
                    if (destino.isNotEmpty()) ":" else ", a la carpeta de la persona.",
                color = c.tinta)
            if (destino.isNotEmpty()) {
                if (destinoRaid.isNotEmpty()) Text("1.º RAID de la PC: $destinoRaid", fontSize = 13.sp, color = c.azul)
                Text((if (destinoRaid.isNotEmpty()) "2.º Servidor: " else "Servidor: ") + destino, fontSize = 13.sp, color = c.azul)
            }
            if (destinoRaid.isNotEmpty())
                Text("Si la PC está apagada, empieza por el servidor y la segunda copia se hace cuando se prende.",
                    fontSize = 13.sp, color = c.tintaSecundaria)
            Text("Sin Android/data ni Android/obb. Lo que borraste del celular también sale del respaldo, pero queda guardado 30 días aparte («anteriores»), por si hace falta.",
                fontSize = 13.sp, color = c.tintaSecundaria)
            FilaCentrada {
                Icono(R.drawable.ic_reloj, c.tintaSecundaria, lado = 16.dp)
                Text(r.texto("ultimoRespaldo"), Modifier.weight(1f), fontSize = 13.sp, color = c.tintaSecundaria)
            }
        }

        if (!disponible)
            Recuadro(c.naranjaSuave, relleno = 14.dp) {
                Text("Esta versión de la app no incluye rsync ni el cliente SSH: el respaldo no está disponible.", color = c.tinta)
            }

        // ── Destino ──
        Seccion("Destino", habilitada = !ocupada) {
            CampoPropiedad(r, "persona", "¿De quién es este celular?", tipo = TipoCampo.Nombre, habilitado = !ocupada, foco = focoPersona)
            Nota("Tu nombre, en una palabra.", Modifier.padding(bottom = 8.dp))
            CampoPropiedad(r, "celular", "Nombre del celular", tipo = TipoCampo.Nombre, habilitado = !ocupada, foco = focoCelular)
        }

        // ── Servidor ──
        Seccion("Servidor", habilitada = !ocupada) {
            Campo(contrasena, { contrasena = it }, "Contraseña del servidor", tipo = TipoCampo.Contrasena,
                habilitado = !ocupada, foco = focoContrasena, alAceptar = { r.empezar(contrasena) })
            Nota("Solo si te la pide: el celular entra con su propia clave, que solo sirve para su respaldo.",
                Modifier.padding(bottom = 8.dp))
            Interruptor("Solo simular (no copia ni borra nada)", r.bool("simular"), !ocupada) { r.poner("simular", it) }
        }

        BotonGrande(
            if (ocupada) "Cancelar" else if (r.bool("simular")) "Simular respaldo" else "Empezar respaldo",
            if (ocupada) R.drawable.ic_cerrar else R.drawable.ic_respaldo,
            if (ocupada) c.rojoRelleno else c.verdeRelleno, habilitado = disponible,
        ) {
            if (ocupada) r.cancelar() else r.empezar(contrasena)
        }

        // ── Restaurar: del servidor al celular ──
        Seccion("Restaurar", habilitada = !ocupada) {
            Text("Trae al celular lo que está en el servidor. No borra nada del celular ni reemplaza lo que acá sea más nuevo.",
                fontSize = 13.sp, color = c.tintaSecundaria)
            if (listado)
                BotonPlano("Volver a mirar el servidor", habilitado = disponible && !ocupada) { r.listar(contrasena) }
            else
                Boton("Ver qué hay en el servidor", habilitado = disponible && !ocupada) { r.listar(contrasena) }
            if (listado) {
                Text("Desde", color = c.tintaSecundaria, fontSize = 13.sp)
                val opcionesVersion = listOf("El respaldo de ahora") + versiones.map { "Lo que salió el " + (it["texto"] as? String ?: "") }
                val elegidaVersion = if (version.isEmpty()) 0 else 1 + versiones.indexOfFirst { it["nombre"] == version }
                Desplegable(opcionesVersion, elegidaVersion, !ocupada) { i ->
                    version = if (i == 0) "" else versiones[i - 1]["nombre"] as? String ?: ""
                    carpeta = ""
                }
                if (version.isNotEmpty())
                    Nota("Son los archivos que ese respaldo sacó (porque ya no estaban en el celular) o reemplazó por otra versión.")
                Text("Qué", color = c.tintaSecundaria, fontSize = 13.sp)
                @Suppress("UNCHECKED_CAST")
                val carpetas = r.carpetas(version)
                Desplegable(listOf("Todo") + carpetas, if (carpeta.isEmpty()) 0 else 1 + carpetas.indexOf(carpeta), !ocupada) { i ->
                    carpeta = if (i == 0) "" else carpetas[i - 1]
                }
                Boton("Restaurar…", Modifier.fillMaxWidth(), habilitado = !ocupada, icono = R.drawable.ic_descargar) {
                    preguntarRestaurar = r.descripcionRestauracion(version, carpeta)
                }
            }
        }

        TarjetaEstado(r.texto("estado"), r.entero("tipoEstado"), ocupada, r.entero("progreso", -1), detalle = r.texto("archivo"))
        Avisos(r.texto("avisos"), r.entero("cantidadAvisos")) { r.limpiarAvisos() }
    }

    preguntarRestaurar?.let { texto ->
        Dialogo("¿Restaurar?", texto + "\n\nNo se borra nada del celular, y lo que acá sea más nuevo no se reemplaza.",
            aceptar = "Sí, restaurar",
            alAceptar = { preguntarRestaurar = null; r.restaurar(contrasena, version, carpeta) },
            alCancelar = { preguntarRestaurar = null })
    }
}

/** Lista desplegable (ComboBox). */
@Composable
fun Desplegable(opciones: List<String>, elegida: Int, habilitado: Boolean = true, alElegir: (Int) -> Unit) {
    val c = colores
    var abierto by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        OutlinedButton({ abierto = true }, Modifier.fillMaxWidth(), enabled = habilitado, shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = c.tinta)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(opciones.getOrElse(elegida) { opciones.firstOrNull() ?: "" }, Modifier.weight(1f), maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Icono(R.drawable.ic_desplegar, c.tintaApagada)
            }
        }
        DropdownMenu(abierto, { abierto = false }, containerColor = c.superficie) {
            opciones.forEachIndexed { i, texto ->
                DropdownMenuItem({ Text(texto, color = if (i == elegida) c.azul else c.tinta) }, { abierto = false; alElegir(i) })
            }
        }
    }
}
