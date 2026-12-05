package com.sebastian.androidmanager

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sebastian.comun.ui.Dialogo
import com.sebastian.comun.ui.DialogoNovedades
import com.sebastian.comun.ui.Icono
import com.sebastian.comun.ui.ItemMenu
import com.sebastian.comun.ui.Linea
import com.sebastian.comun.ui.ModoTema
import com.sebastian.comun.ui.PaginaApps
import com.sebastian.comun.ui.TemaApp
import com.sebastian.comun.ui.TituloChico
import com.sebastian.comun.ui.colores
import java.lang.ref.WeakReference

/**
 * La pantalla de la app. Desde la 1.14.0 la interfaz es Kotlin con Jetpack Compose (antes QML): los campos
 * de texto y el teclado son los nativos de Android. Desde la versión en Kotlin la lógica también lo es (antes C++ en
 * ServicioQt): vive en el proceso (Logica, la crea Aplicacion) y no depende de que esta pantalla exista.
 */
class MainActivity : ComponentActivity() {
    companion object {
        /** La actividad está a la vista (Sistema lo usa para las notificaciones al terminar). */
        var aLaVista = false
            private set
        private var actual: WeakReference<MainActivity>? = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Íconos claros en la barra de estado: queda sobre la barra azul
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        actual = WeakReference(this)
        Logica.sistema.alPedirNotificaciones = { actual?.get()?.pedirNotificaciones() }
        Estado.iniciar()
        leerPagina(intent)
        setContent { App() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        leerPagina(intent)
    }

    // La notificación del recordatorio abre la app con «pagina» = «respaldo»
    private fun leerPagina(intent: Intent?) {
        val pagina = intent?.getStringExtra("pagina") ?: return
        intent.removeExtra("pagina")
        Estado.paginaPedida = pagina
        Estado.mostrarPaginaPedida()
    }

    override fun onStart() {
        super.onStart()
        aLaVista = true
        Logica.sistema.ponerALaVista(true)
        if (Estado.actual == Pantalla.Apps)      // al volver del instalador de Android
            Logica.apps.refrescar()
    }

    override fun onStop() {
        super.onStop()
        aLaVista = false
        Logica.sistema.ponerALaVista(false)
    }

    override fun onDestroy() {
        super.onDestroy()
        // Se salió con «atrás» desde la portada y no hay nada en curso: que no quede nada del servidor andando (la
        // consola de Minecraft, una acción del servidor)
        if (isFinishing && !Logica.sistema.bool("hayTarea")) {
            Logica.servidor.cortarAlSalir()
            Logica.minecraft.cancelarTodo()
        }
        if (actual?.get() === this) actual = null
    }

    fun pedirNotificaciones() {
        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    /** «Cancelar y salir»: corta lo que haya y cierra la app entera. */
    fun salir() {
        Logica.cortarTodo()
        finishAndRemoveTask()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App() {
    val contexto = LocalContext.current
    val oscuro = when (ModoTema.modo) {
        "oscuro" -> true
        "claro" -> false
        else -> isSystemInDarkTheme()
    }
    TemaApp(oscuro) {
        val c = colores
        val cajon = rememberDrawerState(DrawerValue.Closed)
        val enPortada = Estado.pila.size == 1

        // El menú se abre o cierra desde cualquier lado (Estado.menuAbierto) y también deslizando
        LaunchedEffect(Estado.menuAbierto) {
            if (Estado.menuAbierto) cajon.open() else cajon.close()
        }
        LaunchedEffect(cajon) {
            snapshotFlow { cajon.currentValue }.collect { Estado.menuAbierto = it == DrawerValue.Open }
        }

        // «Atrás»: cierra el menú, vuelve a la página anterior o, en la portada con algo en curso, pregunta
        val hayTarea = Logica.sistema.bool("hayTarea")
        BackHandler(enabled = Estado.menuAbierto || !enPortada || hayTarea) {
            when {
                Estado.menuAbierto -> Estado.menuAbierto = false
                Estado.volver() -> {}
                else -> Estado.dialogo = DialogoGlobal.Salir
            }
        }

        ModalNavigationDrawer(
            drawerState = cajon,
            gesturesEnabled = enPortada,      // en una herramienta, deslizar desde el borde no lo abre
            scrimColor = c.velo,
            drawerContent = {
                ModalDrawerSheet(Modifier.widthIn(max = 340.dp).fillMaxWidth(0.82f), drawerContainerColor = c.superficie) {
                    MenuLateral { p -> Estado.menuAbierto = false; Estado.abrir(p) }
                }
            },
        ) {
            Scaffold(
                containerColor = c.fondo,
                topBar = {
                    TopAppBar(
                        title = {
                            Text(tituloDe(Estado.actual), fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        navigationIcon = {
                            if (!enPortada)
                                IconButton({ Estado.volver() }) { Icono(R.drawable.ic_volver, Color.White, lado = 24.dp) }
                            else
                                BotonMenu(punto = Logica.apps.versionNueva.isNotEmpty()) {
                                    Estado.menuAbierto = true
                                }
                        },
                        actions = {
                            if (hayTarea)
                                CircularProgressIndicator(Modifier.padding(end = 14.dp).size(24.dp), color = Color.White,
                                    strokeWidth = 3.dp)
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = c.barra, titleContentColor = Color.White,
                            navigationIconContentColor = Color.White, actionIconContentColor = Color.White),
                    )
                },
                snackbarHost = {
                    SnackbarHost(Estado.avisos, Modifier.navigationBarsPadding().imePadding()) { datos ->
                        Snackbar(datos, containerColor = if (oscuro) Color(0xFFF0EFEC) else Color(0xFF2C2C2A),
                            contentColor = if (oscuro) Color(0xFF0B0B0B) else Color(0xFFF0EFEC),
                            actionColor = if (oscuro) Color(0xFF1F5CA8) else Color(0xFF7FB2EE))
                    }
                },
            ) { relleno ->
                Box(Modifier.padding(top = relleno.calculateTopPadding()).fillMaxSize().imePadding()) {
                    key(Estado.pila.size, Estado.actual) { Pagina(Estado.actual) }
                }
            }
        }

        DialogosGlobales(contexto as MainActivity)
        if (Estado.novedades != null)
            DialogoNovedades(Logica.novedades, soloNuevas = Estado.novedades == true) {
                if (Estado.novedades == true) Logica.novedades.marcarVistas()
                Estado.novedades = null
            }
    }
}

private fun tituloDe(p: Pantalla): String = when (p) {
    is Pantalla.ServidorMinecraft -> Estado.etiquetas[p.nombre] ?: p.nombre.substringAfterLast('/')
    else -> p.titulo
}

@Composable
private fun Pagina(p: Pantalla) {
    when (p) {
        Pantalla.Portada -> Portada()
        is Pantalla.Descargas -> PaginaDescargas(if (p.musica) Logica.musica else Logica.videos)
        Pantalla.Pistas -> PaginaPistas()
        Pantalla.Respaldo -> PaginaRespaldo()
        Pantalla.Servidor -> PaginaServidor()
        Pantalla.Minecraft -> PaginaMinecraft()
        is Pantalla.ServidorMinecraft -> PaginaServidorMinecraft(p.nombre)
        Pantalla.Apps -> PaginaApps(Logica.apps, "Android-Manager")
    }
}

/** Las 3 rayitas, con un puntito naranja si hay una versión nueva (BotonMenu.qml). */
@Composable
private fun BotonMenu(punto: Boolean, alTocar: () -> Unit) {
    val c = colores
    IconButton(alTocar) {
        Box {
            Icono(R.drawable.ic_menu, Color.White, lado = 24.dp)
            if (punto)
                Box(Modifier.offset(x = 16.dp, y = (-2).dp).size(11.dp).background(c.naranja, CircleShape)
                    .border(2.dp, c.barra, CircleShape))
        }
    }
}

/** Menú lateral (el Drawer de Main.qml). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun MenuLateral(ir: (Pantalla) -> Unit) {
    val c = colores
    val contexto = LocalContext.current
    val listas = Logica.herramientas.bool("listas")
    val preparando = Logica.herramientas.bool("preparando")
    val servidor = Logica.servidor.bool("activado")
    val versionNueva = Logica.apps.versionNueva
    Column(Modifier.fillMaxHeight().statusBarsPadding().navigationBarsPadding().padding(top = 8.dp, bottom = 12.dp)) {
        // Dejar apretado el logo abre la sección Servidor (solo Sebastián: ahí se activa)
        Row(
            Modifier.fillMaxWidth().combinedClickable(onLongClick = { ir(Pantalla.Servidor) }, onClick = {})
                .padding(start = 20.dp, end = 16.dp, bottom = 12.dp, top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(painterResource(R.drawable.logo), null, Modifier.height(48.dp))
            Text("Android-Manager", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = c.tinta)
        }
        TituloChico("Herramientas", Modifier.padding(start = 20.dp, top = 4.dp, bottom = 4.dp))
        ItemMenu("Videos", R.drawable.ic_video, habilitado = listas) { ir(Pantalla.Descargas(false)) }
        ItemMenu("Música", R.drawable.ic_musica, habilitado = listas) { ir(Pantalla.Descargas(true)) }
        ItemMenu("Respaldo", R.drawable.ic_respaldo, habilitado = listas) { ir(Pantalla.Respaldo) }
        if (!listas)   // por qué están apagadas las tres de arriba
            Text(
                if (preparando) "Videos, Música y Respaldo se habilitan cuando la app termina de preparar sus herramientas (solo tarda la primera vez después de instalar o actualizar)."
                else "Videos, Música y Respaldo no están disponibles: " + Logica.herramientas.texto("error"),
                Modifier.padding(start = 20.dp, end = 16.dp, bottom = 4.dp), fontSize = 12.sp,
                color = if (preparando) c.tintaApagada else c.rojo,
            )
        if (servidor) {
            ItemMenu("Servidor", R.drawable.ic_servidor) { ir(Pantalla.Servidor) }
            ItemMenu("Minecraft", R.drawable.ic_juego) { ir(Pantalla.Minecraft) }
        }
        Linea(Modifier.padding(vertical = 8.dp))
        ItemMenu("Apps y actualizaciones", R.drawable.ic_paquete, destacado = versionNueva.isNotEmpty()) { ir(Pantalla.Apps) }
        // Qué cambió e informe de fallas; dejarlo apretado prende el modo Sebastián (escondido)
        ItemMenu("Novedades", R.drawable.ic_regalo, alMantener = {
            Logica.novedades.alternarDesarrollador()
            Estado.avisar(if (Logica.novedades.desarrollador) "Modo Sebastián: se ven también las novedades «solo vos»"
                          else "Modo Sebastián apagado")
        }) {
            Estado.menuAbierto = false
            Estado.novedades = false
        }
        // El menú queda abierto: se ve el cambio enseguida
        ItemMenu(if (c.oscuro) "Modo claro" else "Modo oscuro", if (c.oscuro) R.drawable.ic_sol else R.drawable.ic_luna) {
            ModoTema.alternar(contexto, c.oscuro)
        }
        Spacer(Modifier.weight(1f))
        val ytDlp = Logica.herramientas.texto("versionYtDlp")
        Text("Versión " + Logica.sistema.texto("version") + (if (ytDlp.isNotEmpty()) "  ·  yt-dlp $ytDlp" else ""),
            Modifier.padding(start = 20.dp), fontSize = 12.sp, color = c.tintaApagada)
    }
}

@Composable
private fun DialogosGlobales(actividad: MainActivity) {
    val c = colores
    when (val d = Estado.dialogo) {
        DialogoGlobal.VersionNueva -> Dialogo(
            "Versión nueva",
            "Hay una versión nueva de Android-Manager: la ${Logica.apps.versionNueva} (tenés la ${Logica.apps.versionPropia}).\n\n¿La instalo ahora?",
            alAceptar = {
                Estado.dialogo = null
                Logica.apps.actualizarEstaApp()
                Estado.abrir(Pantalla.Apps)
            },
            alCancelar = { Estado.dialogo = null },
        )
        DialogoGlobal.Salir -> Dialogo(
            "¿Salir?", "Hay una descarga o un respaldo en curso. ¿Cancelarlo y salir?",
            aceptar = "Cancelar y salir", cancelar = "Seguir", colorAceptar = c.rojo,
            alAceptar = { Estado.dialogo = null; actividad.salir() },
            alCancelar = { Estado.dialogo = null },
        )
        is DialogoGlobal.ConfirmarDestino -> Dialogo(
            "¿Es la carpeta correcta?", aceptar = "Sí, respaldar",
            alAceptar = { Estado.dialogo = null; Logica.respaldo.confirmarDestino(true) },
            alCancelar = { Estado.dialogo = null; Logica.respaldo.confirmarDestino(false) },
        ) {
            Text("El respaldo va a ir a:", color = c.tinta)
            Text(d.ruta, color = c.azul)
            Text("Lo que haya en esa carpeta y no esté en este celular sale del respaldo (queda 30 días en «anteriores»).",
                color = c.tinta)
        }
        null -> {}
    }
}
