package com.sebastian.androidmanager

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.concurrent.Executors

/**
 * Lado Kotlin del puente con la lógica en C++ (gui/Puente.h). C++ manda las propiedades de cada objeto
 * (Videos, Musica, Respaldo…) cuando cambian y sus señales; acá quedan en estado de Compose, así que
 * las pantallas se redibujan solas. Las pantallas cambian propiedades y llaman funciones con [Objeto].
 *
 * Los pedidos van a C++ por un hilo propio, de a uno y en orden: la interfaz nunca espera a Qt.
 */
object Puente {
    private const val ETIQUETA = "Puente"
    private val principal = Handler(Looper.getMainLooper())
    private val cola = Executors.newSingleThreadExecutor { Thread(it, "puente-qt") }
    private val objetos = HashMap<String, Objeto>()

    /** «Videos.urls» → cuántas escrituras están en camino (solo en el hilo principal). */
    private val pendientes = HashMap<String, Int>()

    /** C++ ya registró todos sus objetos y mandó sus propiedades. */
    var listo by mutableStateOf(false)
        private set

    /** Señales de C++ que no son avisos de cambio de una propiedad (lineaConsola, avisar…). */
    data class Senal(val objeto: String, val nombre: String, val argumentos: List<Any?>) {
        fun texto(i: Int = 0) = argumentos.getOrNull(i) as? String ?: ""
    }
    private val senales_ = MutableSharedFlow<Senal>(extraBufferCapacity = 256)
    val senales: SharedFlow<Senal> = senales_

    /** La pantalla de Android (para pedir permisos); la pone MainActivity. */
    var actividad: WeakReference<MainActivity>? = null

    /** Lo atiende Estado (navegación, avisos) aunque la pantalla no esté a la vista. */
    var alRecibirSenal: ((Senal) -> Unit)? = null
    var alEstarListo: (() -> Unit)? = null

    fun objeto(nombre: String): Objeto = objetos.getOrPut(nombre) { Objeto(nombre) }

    // ── Desde C++ (hilo de Qt) ──

    @JvmStatic
    fun evento(json: String) {
        principal.post { procesar(json) }
    }

    @JvmStatic
    fun pedirNotificaciones() {
        principal.post { actividad?.get()?.pedirNotificaciones() }
    }

    @JvmStatic
    private external fun nativoPedir(pedido: String): String

    private fun procesar(json: String) {
        val mensaje = try {
            JSONObject(json)
        } catch (e: Exception) {
            Log.w(ETIQUETA, "mensaje inválido: $json")
            return
        }
        when (mensaje.optString("t")) {
            "p" -> {
                val nombre = mensaje.getString("o")
                val estado = objeto(nombre).propiedades
                val p = mensaje.getJSONObject("p")
                for (clave in p.keys()) {
                    // Si la interfaz acaba de escribirla, este aviso es el eco de una escritura vieja
                    if ((pendientes["$nombre.$clave"] ?: 0) > 0)
                        continue
                    estado[clave] = aKotlin(p.get(clave))
                }
            }
            "s" -> {
                val a = mensaje.optJSONArray("a") ?: JSONArray()
                val senal = Senal(mensaje.getString("o"), mensaje.getString("s"), List(a.length()) { aKotlin(a.get(it)) })
                alRecibirSenal?.invoke(senal)
                senales_.tryEmit(senal)
            }
            "listo" -> {
                listo = true
                alEstarListo?.invoke()
            }
        }
    }

    // ── Hacia C++ ──

    internal fun pedir(pedido: JSONObject, clavePendiente: String? = null, alResponder: ((Any?) -> Unit)? = null) {
        if (!listo) {
            Log.w(ETIQUETA, "todavía no arrancó la lógica: se descarta $pedido")
            return
        }
        if (clavePendiente != null)
            pendientes[clavePendiente] = (pendientes[clavePendiente] ?: 0) + 1
        val texto = pedido.toString()
        cola.execute {
            val respuesta = try {
                JSONObject(nativoPedir(texto))
            } catch (e: Throwable) {
                JSONObject().put("error", e.toString())
            }
            principal.post {
                if (clavePendiente != null) {
                    val quedan = (pendientes[clavePendiente] ?: 1) - 1
                    if (quedan <= 0) pendientes.remove(clavePendiente) else pendientes[clavePendiente] = quedan
                }
                if (respuesta.has("error"))
                    Log.w(ETIQUETA, "$texto → ${respuesta.optString("error")}")
                else
                    alResponder?.invoke(aKotlin(respuesta.opt("r")))
            }
        }
    }

    internal fun aJson(valor: Any?): Any = when (valor) {
        null -> JSONObject.NULL
        is Map<*, *> -> JSONObject().also { o -> valor.forEach { (k, v) -> o.put(k.toString(), aJson(v)) } }
        is Collection<*> -> JSONArray().also { a -> valor.forEach { a.put(aJson(it)) } }
        else -> valor
    }

    private fun aKotlin(valor: Any?): Any? = when (valor) {
        null, JSONObject.NULL -> null
        is JSONObject -> valor.keys().asSequence().associateWith { aKotlin(valor.get(it)) }
        is JSONArray -> List(valor.length()) { aKotlin(valor.get(it)) }
        else -> valor
    }
}

/** Un objeto de C++ visto desde Kotlin: sus propiedades (estado de Compose) y sus funciones. */
class Objeto(val nombre: String) {
    internal val propiedades: SnapshotStateMap<String, Any?> = mutableStateMapOf()

    fun valor(clave: String): Any? = propiedades[clave]
    fun texto(clave: String): String = propiedades[clave] as? String ?: ""
    fun bool(clave: String): Boolean = propiedades[clave] as? Boolean ?: false
    fun entero(clave: String, siFalta: Int = 0): Int = (propiedades[clave] as? Number)?.toInt() ?: siFalta
    fun real(clave: String, siFalta: Double = 0.0): Double = (propiedades[clave] as? Number)?.toDouble() ?: siFalta

    @Suppress("UNCHECKED_CAST")
    fun lista(clave: String): List<Map<String, Any?>> =
        (propiedades[clave] as? List<*>)?.mapNotNull { it as? Map<String, Any?> } ?: emptyList()

    fun textos(clave: String): List<String> = (propiedades[clave] as? List<*>)?.map { it?.toString() ?: "" } ?: emptyList()

    /** Cambia una propiedad: se ve enseguida en la interfaz y C++ la recibe en orden. */
    fun poner(clave: String, valor: Any?) {
        if (propiedades[clave] == valor)
            return
        propiedades[clave] = valor
        Puente.pedir(JSONObject().put("o", nombre).put("w", clave).put("v", Puente.aJson(valor)), "$nombre.$clave")
    }

    /** Llama a una función Q_INVOKABLE; si devuelve algo, llega a alResponder (en el hilo principal). */
    fun llamar(metodo: String, vararg argumentos: Any?, alResponder: ((Any?) -> Unit)? = null) {
        val a = JSONArray()
        argumentos.forEach { a.put(Puente.aJson(it)) }
        Puente.pedir(JSONObject().put("o", nombre).put("m", metodo).put("a", a), alResponder = alResponder)
    }
}

/**
 * Lo que devuelve una función de C++ (textoCodecVideo, explicacion, carpetas…), para usar en una pantalla.
 * Se vuelve a pedir cuando cambian los argumentos; mientras llega, queda lo anterior (o null).
 */
@Composable
fun Objeto.respuesta(metodo: String, vararg argumentos: Any?): Any? {
    val estado = remember(nombre, metodo) { mutableStateOf<Any?>(null) }
    LaunchedEffect(nombre, metodo, *argumentos) { llamar(metodo, *argumentos) { estado.value = it } }
    return estado.value
}

/** Los objetos de main.cpp, con el mismo nombre que tenían en QML. */
object Qt {
    val herramientas get() = Puente.objeto("Herramientas")
    val videos get() = Puente.objeto("Videos")
    val musica get() = Puente.objeto("Musica")
    val respaldo get() = Puente.objeto("Respaldo")
    val servidor get() = Puente.objeto("Servidor")
    val minecraft get() = Puente.objeto("Minecraft")
    val sistema get() = Puente.objeto("Sistema")
    val apps get() = Puente.objeto("Apps")
    val novedades get() = Puente.objeto("Novedades")
    fun descargados(descargas: Objeto) = Puente.objeto(descargas.nombre + ".descargados")
    fun pistas(descargas: Objeto) = Puente.objeto(descargas.nombre + ".pistas")
}
