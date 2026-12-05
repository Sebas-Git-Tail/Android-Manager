package com.sebastian.androidmanager

import com.sebastian.comun.ui.*
import com.sebastian.androidmanager.base.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Portada (Portada.qml): el logo, los avisos (falta el permiso, se están preparando las herramientas) y una
 * tarjeta por herramienta, que muestra cómo va si está trabajando.
 */
@Composable
fun Portada() {
    val c = colores
    val h = Logica.herramientas
    val listas = h.bool("listas")
    val preparando = h.bool("preparando")
    val esperando = if (preparando) "Se habilita cuando termine de preparar las herramientas." else "No disponible (ver el aviso de arriba)."

    Hoja {
        // ── Encabezado ──
        Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.logo), null, Modifier.height(88.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Descargas y respaldo", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = c.tinta)
                Text("Bajá videos y música, y guardá una copia del celular en el servidor.", color = c.tintaSecundaria)
            }
        }

        // ── Falta el permiso de los archivos ──
        if (!Logica.sistema.bool("accesoArchivos"))
            Recuadro(c.naranjaSuave, borde = c.naranja.copy(alpha = 0.35f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icono(R.drawable.ic_aviso, c.naranja, lado = 22.dp)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Falta un permiso", fontWeight = FontWeight.SemiBold, color = c.tinta)
                        Text("Para guardar en Movies y Music y para respaldar el celular, la app necesita acceso a todos los archivos.",
                            color = c.tintaSecundaria)
                    }
                }
                Boton("Dar acceso", Modifier.align(Alignment.End), color = c.naranja) { Logica.sistema.pedirAcceso() }
            }

        // ── Preparando las herramientas (solo la primera vez) o no se pudo ──
        if (!listas)
            Seccion(relleno = androidx.compose.foundation.layout.PaddingValues(14.dp)) {
                FilaCentrada(espacio = 12.dp) {
                    if (preparando)
                        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                    else
                        Icono(R.drawable.ic_error, c.rojo, lado = 22.dp)
                    Text(if (preparando) "Preparando las herramientas (solo tarda la primera vez)…" else h.texto("error"),
                        Modifier.weight(1f), color = if (preparando) c.tintaSecundaria else c.rojo)
                }
            }

        // ── Herramientas ──
        TituloChico("Herramientas", Modifier.padding(start = 4.dp, top = 8.dp))
        val v = Logica.videos
        TarjetaHerramienta(
            R.drawable.ic_video, "Videos",
            if (v.bool("ocupada")) v.texto("estado") else if (!listas) esperando else "YouTube y redes sociales, en MKV",
            c.azul, habilitada = listas, ocupada = v.bool("ocupada"), progreso = v.entero("progresoArchivo", -1),
        ) { Estado.abrir(Pantalla.Descargas(false)) }
        val m = Logica.musica
        TarjetaHerramienta(
            R.drawable.ic_musica, "Música",
            if (m.bool("ocupada")) m.texto("estado") else if (!listas) esperando else "YouTube Music, con carátula y datos de la canción",
            c.violeta, habilitada = listas, ocupada = m.bool("ocupada"), progreso = m.entero("progresoArchivo", -1),
        ) { Estado.abrir(Pantalla.Descargas(true)) }
        val r = Logica.respaldo
        TarjetaHerramienta(
            R.drawable.ic_respaldo, "Respaldo",
            if (r.bool("ocupada")) r.texto("estado") else if (!listas) esperando else "Copia el celular al servidor. " + r.texto("ultimoRespaldo"),
            c.verde, habilitada = listas, ocupada = r.bool("ocupada"), progreso = r.entero("progreso", -1),
        ) { Estado.abrir(Pantalla.Respaldo) }
    }
}
