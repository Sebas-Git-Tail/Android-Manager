package com.sebastian.androidmanager

import com.sebastian.comun.ui.*
import com.sebastian.androidmanager.base.*
import com.sebastian.androidmanager.nucleo.Eleccion
import com.sebastian.androidmanager.nucleo.OpcionesPistas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * «Formato, calidad, audio y subtítulos» (PaginaPistas.qml): el formato del archivo (tarjetas MKV, MP4 y WebM,
 * MKV de entrada), lo que ofrecen los videos consultados y qué va dentro del archivo. Las opciones vienen
 * ordenadas de Videos.pistas. Volver atrás cancela la descarga (Estado.volver).
 */
@Composable
fun PaginaPistas() {
    val c = colores
    val pistas = Logica.videos.pistas
    var contenedor by remember { mutableStateOf("mkv") }
    var calidad by remember { mutableStateOf(0) }
    var vcodec by remember { mutableStateOf("") }
    var acodec by remember { mutableStateOf("") }
    // Un códec elegido que no entra en el formato nuevo vuelve a «Cualquiera»
    fun elegirContenedor(id: String) {
        contenedor = id
        if (!OpcionesPistas.entraEn(vcodec, id)) vcodec = ""
        if (!OpcionesPistas.entraEn(acodec, id)) acodec = ""
    }
    val audiosMarcados = remember { mutableStateListOf<String>() }
    val subtitulosMarcados = remember { mutableStateListOf<String>() }
    var filtro by remember { mutableStateOf("") }
    var todasAutomaticas by remember { mutableStateOf(false) }

    val calidades = pistas.lista("calidades")
    val codecsVideo = pistas.textos("codecsVideo")
    val codecsAudio = pistas.lista("codecsAudio")
    val audios = pistas.lista("audios")
    val subtitulos = pistas.lista("subtitulos")
    val secundarios = pistas.entero("secundarios")

    Hoja {
        // ── Formato del archivo: una tarjeta por formato con lo bueno y lo malo (como en Bodrio de PC) ──
        Seccion("Formato del archivo") {
            OpcionesPistas.TARJETAS.forEach { t -> TarjetaFormato(t, contenedor == t.id) { elegirContenedor(t.id) } }
            if (calidades.isEmpty())
                Nota(pistas.explicacion(0, "", contenedor))
        }

        // ── Calidad y códecs (los que no entran en el formato elegido se ven apagados y no se pueden tocar) ──
        if (calidades.isNotEmpty())
            Seccion("Calidad") {
                Fila {
                    calidades.forEach { q ->
                        val valor = (q["valor"] as? Number)?.toInt() ?: 0
                        Chip(q["texto"] as? String ?: "", calidad == valor) { calidad = valor }
                    }
                }
                Text("Códec de video", Modifier.padding(top = 4.dp), fontSize = 13.sp, color = c.tintaSecundaria)
                Fila {
                    codecsVideo.forEach { familia ->
                        val texto = pistas.textoCodecVideo(familia, calidad, contenedor).ifEmpty { familia.ifEmpty { "Cualquiera" } }
                        val entra = OpcionesPistas.entraEn(familia, contenedor)
                        Box(Modifier.alpha(if (entra) 1f else 0.4f)) { Chip(texto, vcodec == familia) { if (entra) vcodec = familia } }
                    }
                }
                if (codecsAudio.size > 1) {
                    Text("Códec de audio", Modifier.padding(top = 4.dp), fontSize = 13.sp, color = c.tintaSecundaria)
                    Fila {
                        codecsAudio.forEach { a ->
                            val valor = a["valor"] as? String ?: ""
                            val entra = OpcionesPistas.entraEn(valor, contenedor)
                            val texto = if (valor.isEmpty()) a["texto"] as? String ?: "" else OpcionesPistas.textoCodecAudio(valor, contenedor)
                            Box(Modifier.alpha(if (entra) 1f else 0.4f)) { Chip(texto, acodec == valor) { if (entra) acodec = valor } }
                        }
                    }
                }
                Nota(pistas.explicacion(calidad, vcodec, contenedor), Modifier.padding(top = 4.dp))
            }

        // ── Pistas de audio (la primera marcada es la que suena por defecto) ──
        Seccion("Pistas de audio", relleno = PaddingValues(start = 8.dp, end = 8.dp, top = 14.dp, bottom = 8.dp)) {
            if (audios.size < 2)
                Text("El video tiene una sola pista de audio: no hay otras para elegir.", Modifier.padding(start = 8.dp),
                    color = c.tintaSecundaria)
            else {
                audios.forEach { a ->
                    val idioma = a["idioma"] as? String ?: ""
                    Marca(a["texto"] as? String ?: idioma, idioma in audiosMarcados) {
                        if (it) audiosMarcados.add(idioma) else audiosMarcados.remove(idioma)
                    }
                }
                BotonPlano("Marcar todas", Modifier.align(Alignment.End)) {
                    val todas = audios.all { (it["idioma"] as? String ?: "") in audiosMarcados }
                    audiosMarcados.clear()
                    if (!todas) audios.forEach { audiosMarcados.add(it["idioma"] as? String ?: "") }
                }
            }
        }

        // ── Subtítulos: las traducciones automáticas (YouTube ofrece más de cien) se ven si se piden, si se las
        // busca o si ya están marcadas ──
        Seccion("Subtítulos", relleno = PaddingValues(start = 8.dp, end = 8.dp, top = 14.dp, bottom = 8.dp)) {
            if (subtitulos.isEmpty())
                Text("El video no ofrece subtítulos.", Modifier.padding(start = 8.dp), color = c.tintaSecundaria)
            if (subtitulos.size > 8)
                Campo(filtro, { filtro = it }, "Buscar idioma", Modifier.padding(8.dp), TipoCampo.Nombre)
            if (secundarios > 0)
                Row(Modifier.padding(start = 8.dp)) {
                    Interruptor("Mostrar todas las traducciones automáticas ($secundarios más)", todasAutomaticas) { todasAutomaticas = it }
                }
            val buscado = filtro.trim().lowercase()
            subtitulos.forEach { s ->
                val idioma = s["idioma"] as? String ?: ""
                val texto = s["texto"] as? String ?: idioma
                val marcado = idioma in subtitulosMarcados
                val secundario = s["secundario"] == true
                if (texto.lowercase().contains(buscado) && (!secundario || buscado.isNotEmpty() || todasAutomaticas || marcado))
                    Marca(texto, marcado) { if (it) subtitulosMarcados.add(idioma) else subtitulosMarcados.remove(idioma) }
            }
        }

        FilaCentrada(espacio = 12.dp) {
            BotonPlano("Cancelar", Modifier.weight(1f).height(52.dp)) { Estado.volver() }
            Boton("Descargar", Modifier.weight(1f).height(52.dp), icono = R.drawable.ic_descargar) {
                // En el orden de la lista (no en el que se tocaron), como antes
                val eleccion = Eleccion(
                    audios.map { it["idioma"] as? String ?: "" }.filter { it in audiosMarcados },
                    subtitulos.map { it["idioma"] as? String ?: "" }.filter { it in subtitulosMarcados },
                    calidad, vcodec, acodec, contenedor,
                )
                Logica.videos.continuarConEleccion(eleccion)
                Estado.pistasRespondidas()
            }
        }
    }
}

/**
 * Una tarjeta de formato (las de «Elegí un reproductor» de Bodrio en la PC): nombre, «Recomendado» en el de entrada,
 * una línea, las ventajas (tilde verde) y desventajas (aviso naranja) y la extensión. Se elige tocándola.
 */
@Composable
private fun TarjetaFormato(t: OpcionesPistas.TarjetaContenedor, elegida: Boolean, alTocar: () -> Unit) {
    val c = colores
    val forma = RoundedCornerShape(12.dp)
    Column(
        Modifier.fillMaxWidth().clip(forma)
            .background(if (elegida) c.acentoSuave else Color.Transparent)
            .border(if (elegida) 2.dp else 1.dp, if (elegida) c.azul else c.borde, forma)
            .clickable(onClick = alTocar).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(t.nombre, Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = c.tinta)
            if (t.recomendado)
                // Sobre la tarjeta elegida (fondo acentoSuave) va llena, para que no se pierda
                if (elegida) Insignia("Recomendado", c.azul) else Insignia("Recomendado", c.acentoSuave, c.azul)
            if (elegida)
                Icono(R.drawable.ic_listo, c.azul, lado = 22.dp)
        }
        Text(t.descripcion, color = c.tinta)
        t.puntos.forEach { p ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icono(if (p.bueno) R.drawable.ic_listo else R.drawable.ic_aviso, if (p.bueno) c.verde else c.naranja,
                    Modifier.padding(top = 2.dp), lado = 16.dp)
                Text(p.texto, Modifier.weight(1f), fontSize = 14.sp, color = c.tinta)
            }
        }
        Text(if (elegida) "Archivo .${t.id} · elegido" else "Archivo .${t.id}", fontSize = 12.sp,
            color = if (elegida) c.azul else c.tintaSecundaria)
    }
}

/** Casilla con su texto (CheckDelegate). */
@Composable
fun Marca(texto: String, marcada: Boolean, alCambiar: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { alCambiar(!marcada) }.padding(start = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(texto, Modifier.weight(1f), color = colores.tinta)
        Checkbox(marcada, alCambiar)
    }
}
