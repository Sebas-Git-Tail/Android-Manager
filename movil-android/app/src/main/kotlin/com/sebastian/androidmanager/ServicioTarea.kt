// Servicio en primer plano mientras hay una descarga o un respaldo: sin esto, Android congela la app y sus procesos
// (yt-dlp, rsync) al poco tiempo de pasarla a segundo plano.
//
// La notificación muestra la tarea y cómo va (porcentaje), y al terminar queda un aviso «terminó» o «falló» (si la app
// no está a la vista). Desde Android 15 un servicio «dataSync» puede durar como mucho 6 horas por día: al cumplirse, el
// sistema llama a onTimeout() y el servicio se tiene que ir enseguida (si no, cierra la app); se avisa con una
// notificación y la app lo cuenta al volver (tomarVencido()).
package com.sebastian.androidmanager

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager

class ServicioTarea : Service() {
    companion object {
        private const val CANAL = "tareas"
        private const val CANAL_AVISOS = "avisos"
        private const val ID_NOTIFICACION = 1

        // Lo que muestra la notificación (lo cambia actualizar())
        @Volatile private var titulo = "Android-Manager"
        @Volatile private var texto = "Tarea en curso"
        @Volatile private var progreso = -1
        @Volatile private var activo = false
        @Volatile private var vencido = false

        /**
         * "" si arrancó; si no, por qué (ForegroundServiceStartNotAllowedException: Android no deja empezar un servicio
         * en primer plano con la app en segundo plano).
         */
        fun iniciar(contexto: Context, texto: String): String {
            this.texto = texto
            progreso = -1
            return try {
                contexto.startForegroundService(Intent(contexto, ServicioTarea::class.java))
                ""
            } catch (e: Exception) {
                e.javaClass.simpleName
            }
        }

        fun detener(contexto: Context) {
            contexto.stopService(Intent(contexto, ServicioTarea::class.java))
        }

        /** Cambia lo que dice la notificación (progreso -1: sin porcentaje). */
        fun actualizar(contexto: Context, titulo: String, texto: String, progreso: Int) {
            this.titulo = titulo
            this.texto = texto
            this.progreso = progreso
            if (!activo) return
            try {
                contexto.getSystemService(NotificationManager::class.java).notify(ID_NOTIFICACION, construir(contexto))
            } catch (_: Exception) {
                // sin permiso de notificaciones, o el sistema no deja: la tarea sigue igual
            }
        }

        /** Aviso que queda al terminar una tarea («terminó», «falló»); id distinto por tarea. */
        fun avisarFin(contexto: Context, id: Int, titulo: String, texto: String) {
            try {
                crearCanales(contexto)
                val aviso = Notification.Builder(contexto, CANAL_AVISOS)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(titulo)
                    .setContentText(texto)
                    .setStyle(Notification.BigTextStyle().bigText(texto))
                    .setContentIntent(abrirApp(contexto))
                    .setAutoCancel(true)
                    .build()
                contexto.getSystemService(NotificationManager::class.java).notify(id, aviso)
            } catch (_: Exception) {
                // sin permiso de notificaciones: no se avisa
            }
        }

        /** Si el sistema cortó el servicio por tiempo desde la última vez que se preguntó. */
        fun tomarVencido(): Boolean {
            val v = vencido
            vencido = false
            return v
        }

        private fun crearCanales(contexto: Context) {
            val gestor = contexto.getSystemService(NotificationManager::class.java)
            gestor.createNotificationChannel(NotificationChannel(CANAL, "Descargas y respaldos", NotificationManager.IMPORTANCE_LOW))
            gestor.createNotificationChannel(NotificationChannel(CANAL_AVISOS, "Tareas terminadas", NotificationManager.IMPORTANCE_DEFAULT))
        }

        // Tocar la notificación vuelve a la app
        private fun abrirApp(contexto: Context): PendingIntent {
            val abrir = contexto.packageManager.getLaunchIntentForPackage(contexto.packageName)
            return PendingIntent.getActivity(contexto, 0, abrir, PendingIntent.FLAG_IMMUTABLE)
        }

        private fun construir(contexto: Context): Notification {
            val p = progreso
            return Notification.Builder(contexto, CANAL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(titulo)
                .setContentText(texto)
                .setContentIntent(abrirApp(contexto))
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setProgress(100, p.coerceIn(0, 100), p < 0)
                .build()
        }
    }

    private var cpu: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        crearCanales(this)
        try {
            startForeground(ID_NOTIFICACION, construir(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (_: Exception) {
            // Android 15: ya se usaron las 6 horas del día (o no deja por otro motivo). Sin servicio, la tarea sigue
            // solo mientras la app esté a la vista; la app lo avisa
            vencido = true
            stopSelf()
            return START_NOT_STICKY
        }
        activo = true

        // Con la pantalla apagada, que no se duerman ni el procesador ni el Wi-Fi
        if (cpu == null) {
            cpu = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AndroidManager:tarea")
                .apply { acquire() }
            @Suppress("DEPRECATION")
            wifi = getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "AndroidManager:tarea")
                .apply { acquire() }
        }
        // Si el sistema mata la app, no tiene sentido revivir el servicio solo
        return START_NOT_STICKY
    }

    // Android 15+: se terminó el tiempo de los servicios «dataSync» (6 horas por día). Hay que irse ya.
    override fun onTimeout(startId: Int, tipo: Int) {
        vencido = true
        avisarFin(this, 9, "Android-Manager",
            "Android frenó la tarea en segundo plano (llegó al límite de horas por día). Abrí la app para que siga.")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        activo = false
        cpu?.release()
        wifi?.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
