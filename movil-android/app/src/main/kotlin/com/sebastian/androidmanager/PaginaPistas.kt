package com.sebastian.androidmanager

import com.sebastian.comun.ui.*
import com.sebastian.androidmanager.base.*
import com.sebastian.androidmanager.nucleo.Eleccion
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * «Calidad, audio y subtítulos» (PaginaPistas.qml): lo que ofrecen los videos consultados y qué va dentro
 * del archivo, siempre MKV. Las opciones vienen ordenadas de C++ (Videos.pistas). Volver atrás cancela la
 * descarga (Estado.volver).
 */
@Composable
fun PaginaPistas() {
    val c = colores
    val pistas = Logica.videos.pistas
    var calidad by remember { mutableStateOf(0) }
    var vcodec by remember { mutableStateOf("") }
    var acodec by remember { mutableStateOf("") }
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
        // ── Calidad y códecs ──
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
                        val texto = pistas.textoCodecVideo(familia, calidad).ifEmpty { familia.ifEmpty { "Cualquiera" } }
                        Chip(texto, vcodec == familia) { vcodec = familia }
                    }
                }
                if (codecsAudio.size > 1) {
                    Text("Códec de audio", Modifier.padding(top = 4.dp), fontSize = 13.sp, color = c.tintaSecundaria)
                    Fila {
                        codecsAudio.forEach { a ->
                            val valor = a["valor"] as? String ?: ""
                            Chip(a["texto"] as? String ?: "", acodec == valor) { acodec = valor }
                        }
                    }
                }
                Nota(pistas.explicacion(calidad, vcodec), Modifier.padding(top = 4.dp))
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
                    calidad, vcodec, acodec,
                )
                Logica.videos.continuarConEleccion(eleccion)
                Estado.pistasRespondidas()
            }
        }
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
