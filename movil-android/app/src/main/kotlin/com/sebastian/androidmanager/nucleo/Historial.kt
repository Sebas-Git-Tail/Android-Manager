// Lo que se bajó (Videos o Música), guardado entre una vez y otra: la lista de descargados, las URL que fallaron la
// última vez («Reintentar») y los archivos borrados que todavía se podían deshacer cuando la app se cerró (se terminan
// de borrar al abrirla). Es files/historial-videos.json o historial-musica.json, el mismo archivo de la versión Qt.
package com.sebastian.androidmanager.nucleo

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File

object HistorialDescargas {
    const val MAX_ENTRADAS = 300

    data class Entrada(val nombre: String, val ruta: String, val miniatura: String = "")

    data class Historial(
        val entradas: List<Entrada> = emptyList(),     // la más nueva primero
        val fallidas: List<String> = emptyList(),      // URL
        val papelera: List<String> = emptyList(),      // archivos escondidos esperando el «Deshacer»
    )

    fun guardar(h: Historial): String {
        val entradas = JSONArray()
        h.entradas.take(MAX_ENTRADAS).forEach {
            entradas.put(JSONObject().put("miniatura", it.miniatura).put("nombre", it.nombre).put("ruta", it.ruta))
        }
        return JSONObject()
            .put("descargados", entradas)
            .put("fallidas", JSONArray(h.fallidas))
            .put("papelera", JSONArray(h.papelera))
            .put("version", 1)
            .toString(4)
    }

    /** Lo que no se entienda se ignora. */
    fun cargar(json: String): Historial {
        val raiz = try { JSONObject(json) } catch (_: JSONException) { return Historial() }
        val entradas = mutableListOf<Entrada>()
        val lista = raiz.optJSONArray("descargados") ?: JSONArray()
        for (i in 0 until lista.length()) {
            val o = lista.optJSONObject(i) ?: continue
            val e = Entrada(o.optString("nombre"), o.optString("ruta"), o.optString("miniatura"))
            if (e.ruta.isNotEmpty() && entradas.size < MAX_ENTRADAS)
                entradas += e
        }
        val fallidas = textos(raiz.optJSONArray("fallidas")).map { it.trim() }.filter { it.isNotEmpty() }
        // Solo lo escondido por la app: nunca borrar un archivo cualquiera
        val papelera = textos(raiz.optJSONArray("papelera")).filter { File(it).name.endsWith(".borrando") }
        return Historial(entradas, fallidas, papelera)
    }

    private fun textos(a: JSONArray?): List<String> =
        if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.opt(it) as? String }

    /**
     * El nombre escondido que lleva un archivo mientras se puede deshacer su borrado (misma carpeta: es un rename, no
     * una copia): «/sdcard/Movies/Canal/Video.mkv» → «/sdcard/Movies/Canal/.Video.mkv.borrando».
     */
    fun rutaEscondida(ruta: String): String {
        val f = File(ruta)
        return File(f.parentFile, "." + f.name + ".borrando").path
    }
}
