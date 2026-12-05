package com.sebastian.androidmanager

import com.sebastian.comun.ui.*
import com.sebastian.androidmanager.base.*
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class Accion(val accion: String, val icono: Int, val titulo: String, val detalle: String)

private val acciones = listOf(
    Accion("miniaturas-bodrio", R.drawable.ic_video, "Miniaturas de Bodrio", "Crea las miniaturas que falten de los videos de Bodrio."),
    Accion("descargas", R.drawable.ic_descargar, "Páginas de descargas",
        "Rehace las páginas de Música, Android y Minecraft con lo que haya en esas carpetas."),
    Accion("indices-instituto", R.drawable.ic_libro, "Páginas del Instituto", "Rehace el índice de cada carpeta del Instituto."),
)

/**
 * «Servidor» (PaginaServidor.qml, solo Sebastián): las acciones que corren en el servidor con la clave limitada
 * del celular. Sin activar, explica qué es y ofrece activarla; activada, muestra la clave pública y las acciones.
 */
@Composable
fun PaginaServidor() {
    val c = colores
    val contexto = LocalContext.current
    val s = Logica.servidor
    val activado = s.bool("activado")
    val ocupado = s.bool("ocupado")
    var preguntarDesactivar by remember { mutableStateOf(false) }

    Hoja {
        // ── Qué es ──
        Recuadro(c.azulSuave) {
            Text(if (activado) "Estas acciones corren en el servidor. Este celular entra con su propia clave, que allá solo puede pedir estas acciones: ni siquiera abre una terminal."
                 else "Corre en el servidor las miniaturas de Bodrio y las páginas del sitio. Al activarla, el celular crea su propia clave; hasta que la autorices en el servidor, no puede hacer nada.",
                color = c.tinta)
        }
        if (!s.bool("disponible"))
            Recuadro(c.naranjaSuave, relleno = 14.dp) { Text("Esta versión de la app no incluye el cliente SSH.", color = c.tinta) }

        if (!activado)
            BotonGrande("Activar en este celular", R.drawable.ic_escudo, c.acento, habilitado = s.bool("disponible")) { s.activar() }

        // ── La clave del celular ──
        if (activado)
            Seccion(if (s.bool("autorizado")) "Clave de este celular (autorizada)" else "Clave de este celular") {
                if (!s.bool("autorizado"))
                    Text("Para autorizarla, en el servidor:\nautorizar-equipo.sh celular '<la clave>'", fontSize = 13.sp, color = c.tintaSecundaria)
                Text(s.texto("clavePublica"), fontSize = 12.sp, color = c.azul)
                FilaCentrada {
                    BotonPlano("Copiar clave", icono = R.drawable.ic_pegar) {
                        val clave = s.texto("clavePublica")
                        if (clave.isNotEmpty()) {
                            copiar(contexto, clave)
                            Estado.avisar("Clave copiada")
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    BotonPlano("Desactivar", color = c.rojo, habilitado = !ocupado) { preguntarDesactivar = true }
                }
            }

        // ── Acciones ──
        if (activado)
            acciones.forEach { a ->
                TarjetaHerramienta(a.icono, a.titulo, a.detalle, c.azul, habilitada = !ocupado,
                    ocupada = s.texto("accionActual") == a.accion) { s.ejecutar(a.accion) }
            }

        if (ocupado)
            BotonPlano("Cancelar", Modifier.fillMaxWidth()) { s.cancelar() }

        TarjetaEstado(s.texto("estado"), s.entero("tipoEstado"), ocupado)

        // Lo que fue diciendo el servidor (p. ej. cada miniatura creada)
        if (s.texto("salida").isNotEmpty())
            CajaSalida(s.texto("salida"))
    }

    if (preguntarDesactivar)
        Dialogo("¿Desactivar la sección?",
            "Se borra la clave de este celular. Para volver a usarla vas a tener que autorizar una nueva en el servidor (y conviene quitar la vieja con autorizar-equipo.sh --quitar).",
            aceptar = "Desactivar",
            alAceptar = { preguntarDesactivar = false; s.desactivar() },
            alCancelar = { preguntarDesactivar = false })
}
