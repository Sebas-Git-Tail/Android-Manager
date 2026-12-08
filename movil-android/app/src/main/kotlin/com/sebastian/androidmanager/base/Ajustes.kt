// Los ajustes de la app (nombres del respaldo, fecha del último, destino confirmado, sección Servidor, versión de
// yt-dlp, «Bajar con el servidor»), en las preferencias de Android «ajustes» con las mismas claves de antes.
//
// La versión Qt los tenía en files/Android-Manager.ini (QSettings, formato INI) y «Bajar con el servidor» en el .conf de
// QSettings(): la primera vez se copian de ahí (AjustesIni), así nadie tiene que volver a escribir los nombres del
// respaldo ni volver a confirmar la carpeta. Los archivos viejos quedan donde estaban.
package com.sebastian.androidmanager.base

import android.content.Context
import android.content.SharedPreferences
import com.sebastian.androidmanager.nucleo.AjustesIni
import java.io.File

object Ajustes {
    const val RESPALDO_NOMBRE = "respaldo/nombre"
    const val RESPALDO_CELULAR = "respaldo/celular"
    const val RESPALDO_DESTINO_CONFIRMADO = "respaldo/destinoConfirmado"
    const val RESPALDO_ULTIMO = "respaldo/ultimo"              // milisegundos desde 1970
    const val SERVIDOR_ACTIVADO = "servidor/activado"
    const val SERVIDOR_AUTORIZADO = "servidor/autorizado"
    const val YTDLP_HUELLA = "ytdlp/huella"
    const val YTDLP_VERSION = "ytdlp/version"
    const val DESCARGAS_SERVIDOR = "descargas/servidor"
    const val DESCARGAS_ELEGIR = "descargas/elegir"     // «Elegir formato, calidad, audio y subtítulos»

    private lateinit var prefs: SharedPreferences

    fun iniciar(contexto: Context) {
        prefs = contexto.getSharedPreferences("ajustes", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("migrado_qt", false))
            migrar(contexto)
    }

    fun texto(clave: String, siFalta: String = ""): String = prefs.getString(clave, null) ?: siFalta
    fun tiene(clave: String) = prefs.contains(clave)
    fun bool(clave: String, siFalta: Boolean = false) = prefs.getBoolean(clave, siFalta)
    fun numero(clave: String, siFalta: Long = 0) = prefs.getLong(clave, siFalta)

    fun poner(clave: String, valor: String) = prefs.edit().putString(clave, valor).apply()
    fun poner(clave: String, valor: Boolean) = prefs.edit().putBoolean(clave, valor).apply()
    fun poner(clave: String, valor: Long) = prefs.edit().putLong(clave, valor).apply()
    fun quitar(clave: String) = prefs.edit().remove(clave).apply()

    private fun migrar(contexto: Context) {
        val e = prefs.edit()
        val ini = File(contexto.filesDir, "Android-Manager.ini")
        val viejos = if (ini.isFile) AjustesIni.leer(runCatching { ini.readText() }.getOrDefault("")) else emptyMap()
        for (clave in listOf(RESPALDO_NOMBRE, RESPALDO_CELULAR, RESPALDO_DESTINO_CONFIRMADO, YTDLP_HUELLA, YTDLP_VERSION))
            viejos[clave]?.takeIf { it.isNotEmpty() }?.let { e.putString(clave, it) }
        for (clave in listOf(SERVIDOR_ACTIVADO, SERVIDOR_AUTORIZADO))
            viejos[clave]?.let { e.putBoolean(clave, it == "true") }
        // La fecha del último respaldo: la del .ini o, si no se entiende, la que guardó el recordatorio
        val ultimo = viejos[RESPALDO_ULTIMO]?.let { AjustesIni.fecha(it) }
            ?: contexto.getSharedPreferences("recordatorio", Context.MODE_PRIVATE).getLong("ultimo", 0L).takeIf { it > 0 }
        if (ultimo != null) e.putLong(RESPALDO_ULTIMO, ultimo)
        // QSettings() sin nombre de archivo: un .conf en files/ (Qt lo pone en una subcarpeta)
        contexto.filesDir.walkTopDown().maxDepth(4)
            .filter { it.isFile && it.name.endsWith(".conf") && it.length() < 256 * 1024 }
            .forEach { conf ->
                AjustesIni.leer(runCatching { conf.readText() }.getOrDefault(""))[DESCARGAS_SERVIDOR]
                    ?.let { e.putBoolean(DESCARGAS_SERVIDOR, it == "true") }
            }
        e.putBoolean("migrado_qt", true).apply()
    }
}
