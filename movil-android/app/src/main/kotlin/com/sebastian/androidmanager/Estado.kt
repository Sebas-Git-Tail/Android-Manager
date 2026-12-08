package com.sebastian.androidmanager

import com.sebastian.comun.ui.*
import com.sebastian.androidmanager.base.*
import com.sebastian.androidmanager.base.Senal
import com.sebastian.androidmanager.base.Senales

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Las páginas de la app (antes, la pila de StackView en Main.qml). */
sealed class Pantalla(val titulo: String) {
    data object Portada : Pantalla("Android-Manager")
    data class Descargas(val musica: Boolean) : Pantalla(if (musica) "Música" else "Videos")
    data object Pistas : Pantalla("Formato, calidad, audio y subtítulos")
    data object Respaldo : Pantalla("Respaldo")
    data object Servidor : Pantalla("Servidor")
    data object Minecraft : Pantalla("Minecraft")
    data class ServidorMinecraft(val nombre: String) : Pantalla("")
    data object Apps : Pantalla("Apps y actualizaciones")
}

/** Diálogos que pueden salir desde cualquier página (los pide C++ o el «atrás»). */
sealed class DialogoGlobal {
    data object VersionNueva : DialogoGlobal()
    data object Salir : DialogoGlobal()
    data class ConfirmarDestino(val ruta: String) : DialogoGlobal()
}

/**
 * Estado de la interfaz que no depende de que la pantalla exista: si Android rehace la actividad, la app
 * sigue en la misma página. También atiende las señales de C++ que cambian de página o abren un diálogo.
 */
object Estado {
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val pila = mutableStateListOf<Pantalla>(Pantalla.Portada)
    val actual: Pantalla get() = pila.last()

    var dialogo by mutableStateOf<DialogoGlobal?>(null)
    /** Novedades abiertas: null = cerradas; true = solo lo nuevo (al abrir una versión nueva); false = todas. */
    var novedades by mutableStateOf<Boolean?>(null)
    var menuAbierto by mutableStateOf(false)

    /** La página de Calidad respondió (si se va sin responder, se cancela la descarga). */
    private var pistasRespondidas = false

    /** «Amigos/26.1/26.1.2 SMP-1» → «26.1.2 SMP-1 (Amigos)» (Minecraft.etiqueta), para los títulos. */
    val etiquetas = mutableStateMapOf<String, String>()

    /** Consola del servidor de Minecraft que se está mirando (como mucho 500 líneas). */
    val lineasConsola = mutableStateListOf<String>()

    val avisos = SnackbarHostState()

    /** Página pedida por la notificación del recordatorio («respaldo»), hasta que la lógica esté lista. */
    var paginaPedida: String? = null

    init {
        Senales.alRecibir = ::alRecibir
    }

    /** Al crear la pantalla por primera vez (la lógica ya existe: la crea Aplicacion). */
    private var iniciado = false
    fun iniciar() {
        if (iniciado) return
        iniciado = true
        Logica.herramientas.preparar()
        alEstarListo()
    }

    fun abrir(p: Pantalla) {
        if (p == Pantalla.Pistas)
            pistasRespondidas = false
        if (p == Pantalla.Minecraft)
            EstadoMinecraft.alAbrir()
        pila.add(p)
    }

    /** «Atrás» dentro de la app: falso si ya está en la portada. */
    fun volver(): Boolean {
        if (pila.size <= 1)
            return false
        val saliendo = pila.removeAt(pila.lastIndex)
        if (saliendo == Pantalla.Pistas && !pistasRespondidas)
            Logica.videos.cancelarEleccion()
        return true
    }

    fun pistasRespondidas() {
        pistasRespondidas = true
        volver()
    }

    /**
     * Mensajito abajo (AvisoFlotante.qml). Con botón («Deshacer»): [alBoton] si lo tocan; [alVencer] si se va sin
     * tocarlo (por tiempo o porque llegó otro aviso).
     */
    fun avisar(texto: String, boton: String? = null, alBoton: (() -> Unit)? = null, alVencer: (() -> Unit)? = null) {
        alcance.launch {
            avisos.currentSnackbarData?.dismiss()
            val milisegundos = if (boton != null) 6000L else 3000L
            val resultado = withTimeoutOrNull(milisegundos) {
                avisos.showSnackbar(texto, actionLabel = boton, duration = SnackbarDuration.Indefinite)
            }
            if (resultado == SnackbarResult.ActionPerformed) alBoton?.invoke() else alVencer?.invoke()
        }
    }

    fun mostrarPaginaPedida() {
        val pagina = paginaPedida ?: return
        paginaPedida = null
        if (pagina == "respaldo" && actual != Pantalla.Respaldo && Logica.herramientas.bool("listas"))
            abrir(Pantalla.Respaldo)
    }

    private fun alEstarListo() {
        Logica.sistema.ponerALaVista(MainActivity.aLaVista)
        mostrarPaginaPedida()
        alcance.launch {
            // Lo nuevo de esta versión, la primera vez que se abre (DialogoNovedades.qml)
            delay(900)
            if (Logica.novedades.hayNuevas && novedades == null)
                novedades = true
            // ¿Hay una versión nueva? Marca el menú; pregunta como mucho una vez por día
            delay(3100)
            Logica.apps.buscarActualizacion(false) {
                if (pila.size == 1 && dialogo == null) dialogo = DialogoGlobal.VersionNueva
            }
        }
    }

    private fun alRecibir(s: Senal) {
        when (s.objeto to s.nombre) {
            "Sistema" to "avisar", "Servidor" to "avisar", "Minecraft" to "avisar" -> avisar(s.texto())
            "Videos" to "pedirEleccion" -> abrir(Pantalla.Pistas)
            "Respaldo" to "pedirConfirmacion" -> dialogo = DialogoGlobal.ConfirmarDestino(s.texto())
            "Minecraft" to "lineaConsola" -> {
                lineasConsola.add(s.texto())
                if (lineasConsola.size > 500)
                    lineasConsola.removeRange(0, lineasConsola.size - 500)
            }
            "Minecraft" to "consolaVaciada" -> lineasConsola.clear()
        }
    }
}
