package com.sebastian.androidmanager

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** «Apps y actualizaciones» (comun/ui/qml/PaginaApps.qml): la versión nueva de esta app y las otras para instalar. */
@Composable
fun PaginaApps() {
    val c = colores
    val a = Qt.apps
    val versionNueva = a.texto("versionNueva")
    val actualizando = a.bool("actualizando")
    val progreso = a.real("progresoPropio", -1.0)
    LaunchedEffect(Unit) {
        a.llamar("refrescar")
        a.llamar("buscarActualizacion", true)
    }

    Hoja {
        Seccion("Esta app") {
            FilaCentrada(espacio = 10.dp) {
                Text("Android-Manager " + a.texto("versionPropia"), Modifier.weight(1f), fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold, color = c.tinta)
                val aviso = versionNueva.isNotEmpty() || actualizando
                Insignia(if (actualizando) "Actualizando" else if (versionNueva.isNotEmpty()) "Versión nueva" else "Al día",
                    if (aviso) c.naranjaSuave else c.verde.copy(alpha = 0.15f), if (aviso) c.naranja else c.verde)
            }
            Text(
                if (actualizando) (if (progreso >= 0) "Descargando… ${(progreso * 100).roundToInt()} %" else "Descargando…")
                else if (versionNueva.isNotEmpty()) "Hay una versión nueva: la $versionNueva"
                else "Estás en la última versión.",
                color = if (versionNueva.isNotEmpty()) c.naranja else c.tintaSecundaria,
            )
            if (actualizando)
                Barra(if (progreso < 0) -1 else (progreso * 100).roundToInt())
            if (versionNueva.isNotEmpty() && !actualizando)
                Boton("Actualizar a la $versionNueva") { a.llamar("actualizarEstaApp") }
        }

        val filas = a.lista("filas")
        if (filas.isNotEmpty())
            TituloChico("Otras apps", Modifier.padding(start = 4.dp))
        filas.forEachIndexed { i, fila ->
            val ocupado = fila["ocupado"] == true
            val accion = fila["accion"] as? String ?: ""
            val avance = (fila["progreso"] as? Number)?.toDouble() ?: -1.0
            Seccion {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(c.acentoSuave), contentAlignment = Alignment.Center) {
                        Icono(R.drawable.ic_paquete, c.azul)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(fila["nombre"] as? String ?: "", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = c.tinta)
                        Text(fila["descripcion"] as? String ?: "", fontSize = 13.sp, color = c.tintaSecundaria)
                        Text(fila["estado"] as? String ?: "", fontSize = 12.sp, color = c.tintaApagada)
                        if (ocupado)
                            Barra(if (avance < 0) -1 else (avance * 100).roundToInt())
                    }
                    if (accion.isNotEmpty() && !ocupado)
                        Boton(accion, Modifier.align(Alignment.CenterVertically)) { a.llamar("instalar", i) }
                }
            }
        }
        if (a.texto("mensaje").isNotEmpty())
            Nota(a.texto("mensaje"), Modifier.padding(start = 4.dp, top = 4.dp))
    }
}

/**
 * Novedades (comun/ui/qml/DialogoNovedades.qml): lo nuevo de esta versión o todas, con «Enviar informe de fallas».
 */
@Composable
fun DialogoNovedades(soloNuevas: Boolean, alCerrar: () -> Unit) {
    val c = colores
    val n = Qt.novedades
    var comentando by remember { mutableStateOf(false) }
    var comentario by remember { mutableStateOf("") }
    val texto = (if (soloNuevas) n.texto("textoNuevas") else n.texto("textoTodas"))
        .ifEmpty { "Todavía no hay novedades anotadas para esta versión." }

    Dialogo(
        if (soloNuevas) "Qué hay de nuevo" else "Novedades · versión " + n.texto("version"),
        aceptar = if (soloNuevas) "Entendido" else "Cerrar", cancelar = null,
        alAceptar = alCerrar, alCancelar = alCerrar,
        otro = (if (n.bool("enviandoInforme")) "Enviando…" else "Enviar informe de fallas") to {
            if (!n.bool("enviandoInforme")) {
                comentario = ""
                comentando = true
            }
        },
    ) {
        Text(markdown(texto), color = c.tinta, lineHeight = 21.sp)
        if (n.bool("desarrollador"))
            Nota("Este equipo es tuyo: también ves lo marcado «solo vos».")
        val resultado = Estado.resultadoInforme
        if (resultado.isNotEmpty())
            Text(resultado, color = if (resultado.startsWith("Informe")) c.verde else c.naranja)
    }

    if (comentando)
        Dialogo("Enviar informe de fallas", aceptar = "Enviar", cancelar = "Cancelar",
            alAceptar = {
                comentando = false
                Estado.resultadoInforme = ""
                n.llamar("enviarInforme", comentario)
            },
            alCancelar = { comentando = false },
        ) {
            Text("Contá qué pasó (opcional). Se manda junto con el registro de la app, sin tus datos.", color = c.tintaSecundaria)
            Campo(comentario, { comentario = it }, "Por ejemplo: se cerró al apretar Sincronizar", lineas = 4)
        }
}

/** Lo poco de Markdown que usa Novedades: renglones con «- », **negrita** y *cursiva*. */
private fun markdown(texto: String): AnnotatedString = buildAnnotatedString {
    // Novedades corta los renglones largos: se vuelven a unir los que siguen a una viñeta
    val parrafos = mutableListOf<String>()
    texto.lines().forEach { linea ->
        val l = linea.trimEnd()
        when {
            l.isBlank() -> parrafos.add("")
            l.startsWith("- ") || l.startsWith("**") || parrafos.isEmpty() || parrafos.last().isEmpty() -> parrafos.add(l)
            else -> parrafos[parrafos.lastIndex] = parrafos.last() + " " + l.trim()
        }
    }
    parrafos.forEachIndexed { i, p ->
        if (i > 0) append("\n")
        val cuerpo = if (p.startsWith("- ")) { append("•  "); p.removePrefix("- ") } else p
        val partes = Regex("""\*\*(.+?)\*\*|\*(.+?)\*""").findAll(cuerpo)
        var desde = 0
        for (parte in partes) {
            append(cuerpo.substring(desde, parte.range.first))
            val negrita = parte.groupValues[1]
            if (negrita.isNotEmpty())
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(negrita) }
            else
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(parte.groupValues[2]) }
            desde = parte.range.last + 1
        }
        append(cuerpo.substring(desde))
    }
}
