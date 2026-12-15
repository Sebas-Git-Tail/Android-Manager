// Lo que la interfaz necesita del celular y de la app en general: el permiso de acceso a los archivos, el servicio en
// primer plano mientras hay una tarea (con su notificación: cómo va y, al terminar, si salió bien) y la salida con una
// tarea en curso.
//
// Propiedades: accesoArchivos, hayTarea, version, aLaVista.
package com.sebastian.androidmanager.logica

import com.sebastian.androidmanager.ServicioTarea
import com.sebastian.androidmanager.base.Objeto
import com.sebastian.androidmanager.base.Plataforma
import com.sebastian.androidmanager.base.Temporizador
import com.sebastian.androidmanager.base.enPrincipal

class Sistema(
    version: String,
    private val videos: Descargas,
    private val musica: Descargas,
    private val respaldo: Respaldo,
) : Objeto("Sistema") {
    /** Los permisos se piden desde una pantalla: lo hace MainActivity. */
    var alPedirNotificaciones: (() -> Unit)? = null

    // La notificación se actualiza como mucho una vez por segundo
    private val notificacion = Temporizador(1000) { mostrarProgreso() }
    private var servicioActivo = false     // se pidió el servicio y Android lo aceptó
    private var hayTareaAntes = false
    private var notificacionesPedidas = false

    val hayTarea get() = videos.ocupada || musica.ocupada || respaldo.ocupada
    val aLaVista get() = bool("aLaVista")

    init {
        this["version"] = version
        this["aLaVista"] = true
        this["hayTarea"] = false
        this["accesoArchivos"] = Plataforma.tieneAccesoArchivos()
        val cambioProgreso = { if (servicioActivo && !notificacion.activo) notificacion.empezar() }
        for (d in listOf(videos, musica)) {
            d.alCambiarOcupada = {
                actualizarServicio()
                if (!d.ocupada) tareaTerminada(d)
            }
            d.alCambiarProgreso = cambioProgreso
        }
        respaldo.alCambiarOcupada = {
            actualizarServicio()
            if (!respaldo.ocupada) tareaTerminada(respaldo)
        }
        respaldo.alCambiarProgreso = cambioProgreso
        respaldo.alSoltarPc = { actualizarServicio() }
    }

    /** La interfaz avisa cuando la app pasa a primer plano o a segundo plano. */
    fun ponerALaVista(valor: Boolean) {
        if (valor == aLaVista) return
        this["aLaVista"] = valor
        if (!valor) return
        actualizarAcceso()     // al volver de Ajustes, el permiso puede haber cambiado
        if (ServicioTarea.tomarVencido()) {
            servicioActivo = false
            if (hayTarea)
                emitir("avisar", "Android frenó la tarea en segundo plano (límite de horas por día). Mientras la app esté abierta, sigue.")
        }
        // Si Android no dejó empezar el servicio (la app estaba en segundo plano), se prueba de nuevo ahora
        if (hayTarea && !servicioActivo) iniciarServicio()
    }

    fun actualizarAcceso() {
        this["accesoArchivos"] = Plataforma.tieneAccesoArchivos()
    }

    /** Abre la pantalla de Ajustes de esta app. */
    fun pedirAcceso() = Plataforma.pedirAccesoArchivos()

    /** Antes de salir con una tarea en curso: corta sin esperar. */
    fun cancelarTodo() {
        videos.cortarAlSalir()
        musica.cortarAlSalir()
        respaldo.cortarAlSalir()
    }

    // Una tarea sigue aunque se vuelva a la portada o se cambie de app: el servicio en primer plano (con su notificación)
    // evita que Android cierre la app mientras tanto
    private fun actualizarServicio() {
        this["hayTarea"] = hayTarea
        // También mientras falta apagar la PC de un respaldo que se canceló (son un par de minutos)
        val tarea = hayTarea || respaldo.esperandoPc
        if (tarea == hayTareaAntes) return
        hayTareaAntes = tarea
        if (tarea) {
            if (!notificacionesPedidas) {
                notificacionesPedidas = true
                alPedirNotificaciones?.invoke()
            }
            iniciarServicio()
        } else {
            notificacion.parar()
            servicioActivo = false
            ServicioTarea.detener(Plataforma.contexto)
        }
    }

    private fun iniciarServicio() {
        val error = ServicioTarea.iniciar(Plataforma.contexto, if (respaldo.ocupada) "Respaldo en curso" else "Descarga en curso")
        servicioActivo = error.isEmpty()
        if (servicioActivo) mostrarProgreso()
        else emitir("avisar", "Android no dejó seguir la tarea en segundo plano: dejá la app abierta hasta que termine.")
    }

    // La notificación dice qué se está haciendo y cuánto falta del archivo actual
    private fun mostrarProgreso() {
        if (!servicioActivo) return
        if (respaldo.ocupada) {
            ServicioTarea.actualizar(Plataforma.contexto, if (respaldo.restaurando) "Restaurando" else "Respaldo", respaldo.estado, respaldo.progreso)
            return
        }
        for (d in listOf(videos, musica)) {
            if (!d.ocupada) continue
            var texto = d.estado
            if (d.total > 1) texto = "${minOf(d.hechas + 1, d.total)} de ${d.total} · $texto"
            ServicioTarea.actualizar(Plataforma.contexto, if (d.musica) "Música" else "Videos", texto, d.progresoArchivo)
            return
        }
        if (respaldo.esperandoPc)
            ServicioTarea.actualizar(Plataforma.contexto, "Respaldo", "Esperando para apagar la PC de Sebastián…", -1)
    }

    // Si la app no está a la vista, queda un aviso con cómo terminó (el texto de estado ya está puesto un instante
    // después de que deja de estar ocupada)
    private fun tareaTerminada(tarea: Objeto) {
        enPrincipal {
            if (aLaVista) return@enPrincipal
            var titulo: String
            val estado: String
            val tipo: Int     // 0 info (cancelada), 1 bien, 2 mal
            val id: Int
            if (tarea === respaldo) {
                titulo = "Respaldo"; estado = respaldo.estado; tipo = respaldo.tipoEstado; id = 4
            } else {
                val d = tarea as Descargas
                titulo = if (d.musica) "Música" else "Videos"; estado = d.estado; tipo = d.tipoEstado; id = if (d.musica) 3 else 2
            }
            if (estado.isEmpty()) return@enPrincipal
            if (tipo == 1) titulo = "$titulo: terminó" else if (tipo == 2) titulo = "$titulo: falló"
            ServicioTarea.avisarFin(Plataforma.contexto, id, titulo, estado)
        }
    }
}
