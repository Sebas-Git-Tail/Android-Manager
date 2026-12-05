// Lo que contesta el servidor sobre una descarga («Bajar con el servidor», GET api/trabajos/ID de descargas_web.py):
//   {"estado": "descargando", "actual": "Video.mkv", "item": "2 de 5", "porcentaje": 40,
//    "urls": [{"url": "...", "estado": "listo|parcial|error|…", "error": "..."}],
//    "carpetas": [{"nombre": "Canal", "archivos": [{"nombre": "Video.mkv", "tamano": 123, "miniatura": true}]}]}
package com.sebastian.androidmanager.nucleo

import org.json.JSONArray
import org.json.JSONObject

object TrabajoServidor {
    /** listo, error, cancelado o perdido: el servidor ya no va a hacer nada más con ese trabajo. */
    fun terminado(estado: String) = estado == "listo" || estado == "error" || estado == "cancelado" || estado == "perdido"

    private val PROHIBIDOS = Regex("[\\x00-\\x1f\"*:<>?\\\\|/]")

    /** En /sdcard Android no deja usar algunos caracteres que en Linux sí valen: se cambian por «_». */
    fun nombreSeguro(nombre: String): String {
        val n = nombre.replace(PROHIBIDOS, "_").trim()
        return if (n.isEmpty() || n == "." || n == "..") "_" else n
    }

    data class Archivo(val carpeta: String, val nombre: String, val tamano: Long = 0, val miniatura: Boolean = false)
    data class UrlFallida(val url: String, val error: String)

    data class Estado(
        val estado: String = "",            // en cola, descargando, listo, error, cancelado, perdido
        val actual: String = "",            // el archivo que está bajando el servidor
        val item: String = "",              // «2 de 5»
        val porcentaje: Int = 0,
        val hechasUrls: Int = 0,            // las que ya terminó (bien, a medias o mal)
        val sinTerminar: Int = 0,           // las que todavía no terminaron
        val archivos: List<Archivo> = emptyList(),      // los terminados, en el orden en que vienen
        val fallidas: List<UrlFallida> = emptyList(),   // las que terminaron con error o a medias
    )

    fun leer(trabajo: JSONObject): Estado {
        val archivos = mutableListOf<Archivo>()
        val carpetas = trabajo.optJSONArray("carpetas") ?: JSONArray()
        for (i in 0 until carpetas.length()) {
            val carpeta = carpetas.optJSONObject(i) ?: continue
            val nombreCarpeta = carpeta.optString("nombre")
            val lista = carpeta.optJSONArray("archivos") ?: continue
            for (j in 0 until lista.length()) {
                val a = lista.optJSONObject(j) ?: continue
                val archivo = Archivo(nombreCarpeta, a.optString("nombre"), a.optDouble("tamano", 0.0).toLong(), a.optBoolean("miniatura", false))
                if (archivo.nombre.isNotEmpty())
                    archivos += archivo
            }
        }
        var hechas = 0
        var sinTerminar = 0
        val fallidas = mutableListOf<UrlFallida>()
        val urls = trabajo.optJSONArray("urls") ?: JSONArray()
        for (i in 0 until urls.length()) {
            val url = urls.optJSONObject(i) ?: JSONObject()
            val estado = url.optString("estado")
            if (estado == "listo" || estado == "parcial" || estado == "error")
                hechas++
            if (estado == "error" || estado == "parcial")
                fallidas += UrlFallida(url.optString("url"), url.optString("error"))
            else if (estado != "listo")
                sinTerminar++
        }
        return Estado(trabajo.optString("estado"), trabajo.optString("actual"), trabajo.optString("item"),
            trabajo.optInt("porcentaje", 0), hechas, sinTerminar, archivos, fallidas)
    }
}
