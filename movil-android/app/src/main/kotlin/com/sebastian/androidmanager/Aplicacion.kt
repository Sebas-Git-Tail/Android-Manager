// El proceso de la app: informe de fallas, ajustes, tema y la lógica (lo que antes era main.cpp). La lógica vive
// mientras viva el proceso, así una descarga o un respaldo no se cortan si Android rehace la pantalla. Las
// herramientas (yt-dlp, rsync…) se preparan recién al abrir la pantalla (Estado.iniciar): si el proceso arranca por el
// recordatorio de respaldo después de reiniciar, no descomprime nada.
package com.sebastian.androidmanager

import android.app.Application
import com.sebastian.androidmanager.base.Ajustes
import com.sebastian.androidmanager.base.Plataforma
import com.sebastian.androidmanager.logica.Descargas
import com.sebastian.androidmanager.logica.Herramientas
import com.sebastian.androidmanager.logica.Minecraft
import com.sebastian.androidmanager.logica.Respaldo
import com.sebastian.androidmanager.logica.Servidor
import com.sebastian.androidmanager.logica.Sistema
import com.sebastian.comun.apps.ModeloApps
import com.sebastian.comun.red.Http
import com.sebastian.comun.soporte.Fallas
import com.sebastian.comun.soporte.Novedades
import com.sebastian.comun.ui.ModoTema

/** Los objetos de la lógica, con los mismos nombres que tenían en QML (y después en Puente). */
object Logica {
    lateinit var herramientas: Herramientas; private set
    lateinit var videos: Descargas; private set
    lateinit var musica: Descargas; private set
    lateinit var respaldo: Respaldo; private set
    lateinit var servidor: Servidor; private set
    lateinit var minecraft: Minecraft; private set
    lateinit var sistema: Sistema; private set
    lateinit var apps: ModeloApps; private set
    lateinit var novedades: Novedades; private set

    fun crear(app: Application) {
        val version = BuildConfig.VERSION_NAME
        herramientas = Herramientas(app)
        videos = Descargas(false, herramientas)
        musica = Descargas(true, herramientas)
        respaldo = Respaldo(herramientas)
        servidor = Servidor(herramientas)          // sección Servidor (solo Sebastián: se activa a mano)
        minecraft = Minecraft(herramientas, servidor)    // sección Minecraft (usa la clave de Servidor)
        sistema = Sistema(version, videos, musica, respaldo)
        apps = ModeloApps(app, "Android-Manager", version)
        novedades = Novedades(app, version)        // también trae de la versión Qt la última novedad vista y el tema
    }

    /** Al cerrar la app con algo en curso: que no queden procesos sueltos (se cortan sin esperar). */
    fun cortarTodo() {
        sistema.cancelarTodo()
        servidor.cortarAlSalir()
        minecraft.cancelarTodo()
    }
}

class Aplicacion : Application() {
    override fun onCreate() {
        super.onCreate()
        // Los mismos nombres que la versión Qt (User-Agent y applicationName en los informes)
        Http.agente = "Android-Manager"
        Fallas.iniciar(this, "Android-Manager", BuildConfig.VERSION_NAME)   // también carga files/servidor.json
        Plataforma.iniciar(this)
        Ajustes.iniciar(this)          // la primera vez, trae los ajustes de la versión Qt (files/Android-Manager.ini)
        Logica.crear(this)
        ModoTema.cargar(this)
    }
}
