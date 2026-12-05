// Base de la lógica (Videos, Música, Respaldo, Servidor, Minecraft, Sistema, Herramientas): cada objeto guarda sus
// propiedades en estado de Compose, así las pantallas se redibujan solas cuando cambian, con los mismos nombres que
// tenían en la versión Qt («estado», «ocupada», «progresoArchivo»…). Todo corre en el hilo principal, como el bucle
// de eventos de Qt; lo lento (procesos, red) va en hilos aparte y vuelve con enPrincipal().
//
// Hasta la 1.14.0 esto era C++ (gui/) corriendo en un servicio de Qt y la interfaz lo veía por un puente JSON
// (Puente.kt); ahora es Kotlin y la interfaz lo usa directo.
package com.sebastian.androidmanager.base

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshots.SnapshotStateMap
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/** Algo que la lógica le avisa a la interfaz (abrir una página, un mensajito, una línea de la consola…). */
data class Senal(val objeto: String, val nombre: String, val argumentos: List<Any?> = emptyList()) {
    fun texto(i: Int = 0) = argumentos.getOrNull(i) as? String ?: ""
}

object Senales {
    /** Lo atiende Estado (navegación, avisos) aunque la pantalla no esté a la vista. */
    var alRecibir: ((Senal) -> Unit)? = null
    private val flujo_ = MutableSharedFlow<Senal>(extraBufferCapacity = 256)
    val flujo: SharedFlow<Senal> = flujo_

    fun emitir(s: Senal) {
        alRecibir?.invoke(s)
        flujo_.tryEmit(s)
    }
}

abstract class Objeto(val nombre: String) {
    val propiedades: SnapshotStateMap<String, Any?> = mutableStateMapOf()

    fun valor(clave: String): Any? = propiedades[clave]
    fun texto(clave: String): String = propiedades[clave] as? String ?: ""
    fun bool(clave: String): Boolean = propiedades[clave] as? Boolean ?: false
    fun entero(clave: String, siFalta: Int = 0): Int = (propiedades[clave] as? Number)?.toInt() ?: siFalta
    fun real(clave: String, siFalta: Double = 0.0): Double = (propiedades[clave] as? Number)?.toDouble() ?: siFalta

    @Suppress("UNCHECKED_CAST")
    fun lista(clave: String): List<Map<String, Any?>> =
        (propiedades[clave] as? List<*>)?.mapNotNull { it as? Map<String, Any?> } ?: emptyList()

    fun textos(clave: String): List<String> = (propiedades[clave] as? List<*>)?.map { it?.toString() ?: "" } ?: emptyList()

    /** La interfaz cambia una propiedad del formulario (lo escrito en un campo, una casilla). */
    fun poner(clave: String, valor: Any?) {
        if (propiedades[clave] == valor) return
        propiedades[clave] = valor
        alEscribir(clave, valor)
    }

    /** Lo que hace cada objeto cuando la interfaz le cambia una propiedad. */
    protected open fun alEscribir(clave: String, valor: Any?) {}

    /** La lógica pone una propiedad (la interfaz se redibuja si cambió). */
    protected operator fun set(clave: String, valor: Any?) {
        if (propiedades[clave] != valor || !propiedades.containsKey(clave))
            propiedades[clave] = valor
    }

    protected fun emitir(senal: String, vararg argumentos: Any?) = Senales.emitir(Senal(nombre, senal, argumentos.toList()))
}
