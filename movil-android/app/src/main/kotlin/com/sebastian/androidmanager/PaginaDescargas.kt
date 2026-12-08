package com.sebastian.androidmanager

import com.sebastian.comun.ui.*
import com.sebastian.androidmanager.base.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import com.sebastian.androidmanager.logica.Descargas
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * «Videos» y «Música» (PaginaDescargas.qml): la misma página para los dos objetos Descargas de C++.
 * Enlaces, opciones, el botón grande, cómo va y lo que ya se bajó.
 */
@Composable
fun PaginaDescargas(modelo: Descargas) {
    val c = colores
    val contexto = LocalContext.current
    val musica = modelo.bool("musica")
    val ocupada = modelo.bool("ocupada")
    val urls = modelo.texto("urls")

    Hoja {
        // ── Enlaces ──
        Seccion(if (musica) "Enlaces de YouTube Music" else "Enlaces", habilitada = !ocupada) {
            CampoPropiedad(modelo, "urls", "Pegá o escribí los enlaces", tipo = TipoCampo.Url, lineas = 5, habilitado = !ocupada)
            Nota(if (musica) "Uno por línea (music.youtube.com/…): se bajan de a uno, en orden."
                 else "Uno por línea (youtube.com/…, youtu.be/… o de redes sociales): se bajan de a uno, en orden.")
            Fila {
                BotonPlano("Pegar", icono = R.drawable.ic_pegar, habilitado = !ocupada) {
                    val texto = textoDelPortapapeles(contexto)
                    if (texto.isEmpty()) Estado.avisar("No hay nada copiado.") else modelo.pegarTexto(texto)
                }
                if (musica)
                    BotonPlano("Abrir YouTube Music", icono = R.drawable.ic_abrir) { abrirEnlace(contexto, "https://music.youtube.com") }
                if (urls.isNotEmpty())
                    BotonPlano("Borrar todo", icono = R.drawable.ic_cerrar, color = c.tintaSecundaria, habilitado = !ocupada) {
                        modelo.poner("urls", "")
                    }
            }
        }

        // ── Opciones ──
        Seccion("Opciones", habilitada = !ocupada) {
            if (!musica) {
                Text("Guardar", color = c.tintaSecundaria, fontSize = 13.sp)
                Segmentos(listOf("YouTube", "Redes sociales"), modelo.entero("plataforma")) {
                    if (!ocupada) modelo.poner("plataforma", it)
                }
                if (modelo.entero("plataforma") == 0)
                    Nota("Van a Movies/Yt-dlp.")
                else
                    CampoPropiedad(modelo, "carpeta", "Carpeta", tipo = TipoCampo.Nombre, habilitado = !ocupada)
            } else {
                Nota("Van a Music, en una carpeta por artista.")
                Interruptor("Bajar la playlist completa", modelo.bool("playlist"), !ocupada) { modelo.poner("playlist", it) }
            }
            if (!musica)
                Interruptor("Elegir formato, calidad, audio y subtítulos", modelo.bool("elegirPistas"), !ocupada) { modelo.poner("elegirPistas", it) }
            Interruptor("Bajar con el servidor", modelo.bool("usarServidor"), !ocupada) { modelo.poner("usarServidor", it) }
            Nota(if (modelo.bool("usarServidor"))
                     "Lo baja el servidor con las cookies de su navegador (siempre activadas) y después llega al celular."
                 else "Se baja en el celular, sin cookies: algunos videos o canciones pueden fallar.")
        }

        // ── Descargar / Cancelar ──
        BotonGrande(if (ocupada) "Cancelar" else "Descargar", if (ocupada) R.drawable.ic_cerrar else R.drawable.ic_descargar,
            if (ocupada) c.rojoRelleno else c.acento) {
            if (ocupada) modelo.cancelar() else modelo.descargar()
        }

        // Lo que falló la última vez (se recuerda aunque se cierre la app)
        val fallidas = modelo.entero("cantidadFallidas")
        if (!ocupada && fallidas > 0)
            Recuadro(c.naranjaSuave, relleno = 12.dp) {
                FilaCentrada {
                    Text(if (fallidas == 1) "Un enlace no se pudo bajar la última vez." else "$fallidas enlaces no se pudieron bajar la última vez.",
                        Modifier.weight(1f), color = c.tinta)
                    BotonPlano("Reintentar", color = c.naranja) { modelo.reintentar() }
                    IconButton({ modelo.olvidarFallidas() }) { Icono(R.drawable.ic_cerrar, c.tintaApagada) }
                }
            }

        TarjetaEstado(modelo.texto("estado"), modelo.entero("tipoEstado"), ocupada, modelo.entero("progresoArchivo", -1),
            hechas = modelo.entero("hechas"), total = modelo.entero("total"))

        // ── Lo que se bajó (se recuerda entre una vez y otra) ──
        val descargados = modelo.descargados
        val filas = descargados.lista("filas")
        if (filas.isNotEmpty())
            Seccion(if (musica) "Canciones descargadas" else "Videos descargados",
                relleno = PaddingValues(start = 8.dp, end = 8.dp, top = 14.dp, bottom = 8.dp)) {
                filas.forEachIndexed { i, fila ->
                    val ruta = fila["ruta"] as? String ?: ""
                    key(ruta) {
                        FilaDescargado(fila["nombre"] as? String ?: "", fila["miniatura"] as? String ?: "", musica,
                            alTocar = { abrirArchivo(contexto, ruta) },
                            alBorrar = { borrar(modelo, i, ruta) })
                    }
                }
                FilaCentrada(Modifier.padding(start = 8.dp)) {
                    Text(if (musica) "Tocá una para escucharla." else "Tocá uno para verlo.", Modifier.weight(1f),
                        fontSize = 12.sp, color = c.tintaApagada)
                    // Solo la lista: los archivos quedan
                    BotonPlano("Vaciar lista", color = c.tintaSecundaria, tamano = 12) { modelo.vaciarHistorial() }
                }
            }

        Avisos(modelo.texto("avisos"), modelo.entero("cantidadAvisos")) { modelo.limpiarAvisos() }
    }
}

/**
 * Borrar sin preguntar, con «Deshacer» unos segundos: el archivo queda escondido hasta que se va el aviso
 * (o se cierra la app) y recién ahí se borra del celular.
 */
private fun borrar(modelo: Descargas, fila: Int, ruta: String) {
    if (modelo.borrar(fila))
        Estado.avisar("Borrado", "Deshacer",
                alBoton = { modelo.deshacerBorrado(ruta) },
                alVencer = { modelo.confirmarBorrado(ruta) })
}

@Composable
private fun FilaDescargado(nombre: String, miniatura: String, musica: Boolean, alTocar: () -> Unit, alBorrar: () -> Unit) {
    val c = colores
    val imagen by produceState<android.graphics.Bitmap?>(null, miniatura) {
        value = if (miniatura.isEmpty()) null else withContext(Dispatchers.IO) { runCatching { cargarMiniatura(miniatura, 104) }.getOrNull() }
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = alTocar).padding(start = 8.dp, top = 6.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.width(if (musica) 52.dp else 92.dp).size(height = 52.dp, width = if (musica) 52.dp else 92.dp)
                .clip(RoundedCornerShape(8.dp)).background(if (c.oscuro) Color(0xFF2A2A29) else Color(0xFFECEBE7)),
            contentAlignment = Alignment.Center,
        ) {
            val bitmap = imagen
            if (bitmap != null)
                Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else
                Icono(if (musica) R.drawable.ic_musica else R.drawable.ic_video, c.tintaApagada, lado = 22.dp)
        }
        Text(nombre, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, color = c.tinta)
        IconButton(alBorrar) { Icono(R.drawable.ic_borrar, c.tintaApagada) }
    }
}
