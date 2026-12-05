// Recordatorio de respaldo: si pasan varios días sin respaldar el celular, aparece una notificación que al tocarla abre
// la app en la página Respaldo. El respaldo en sí no puede ser automático: la contraseña del servidor se escribe cada
// vez y no se guarda en ningún lado.
// La alarma la programa la app después de cada respaldo (Respaldo.anotarRespaldoHecho) y se vuelve a programar sola si
// el celular se reinicia.
package com.sebastian.androidmanager

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class Recordatorio : BroadcastReceiver() {
    companion object {
        private const val CANAL = "recordatorios"
        private const val ID_NOTIFICACION = 2
        private const val AJUSTES = "recordatorio"
        private const val DIA = 24L * 60 * 60 * 1000

        /** ultimoRespaldo: en milisegundos desde 1970. dias: 0 desactiva el recordatorio. */
        fun programar(contexto: Context, ultimoRespaldo: Long, dias: Int) {
            contexto.getSharedPreferences(AJUSTES, Context.MODE_PRIVATE).edit()
                .putLong("ultimo", ultimoRespaldo).putLong("aviso", ultimoRespaldo + dias * DIA)
                .putInt("dias", dias).apply()
            reprogramar(contexto)
        }

        private fun alarma(contexto: Context): PendingIntent = PendingIntent.getBroadcast(contexto, 0,
            Intent(contexto, Recordatorio::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        private fun reprogramar(contexto: Context) {
            val ajustes = contexto.getSharedPreferences(AJUSTES, Context.MODE_PRIVATE)
            val aviso = ajustes.getLong("aviso", 0)
            val dias = ajustes.getInt("dias", 0)
            val alarmas = contexto.getSystemService(AlarmManager::class.java)
            alarmas.cancel(alarma(contexto))
            if (aviso <= 0 || dias <= 0) return
            // Si ya pasó, en un minuto. Inexacta: no hace falta el permiso de alarmas exactas
            val cuando = maxOf(aviso, System.currentTimeMillis() + 60 * 1000)
            alarmas.set(AlarmManager.RTC, cuando, alarma(contexto))
        }
    }

    override fun onReceive(contexto: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            reprogramar(contexto)
            return
        }
        val ajustes = contexto.getSharedPreferences(AJUSTES, Context.MODE_PRIVATE)
        val ultimo = ajustes.getLong("ultimo", 0)
        if (ultimo <= 0) return
        val dias = (System.currentTimeMillis() - ultimo) / DIA

        val notificaciones = contexto.getSystemService(NotificationManager::class.java)
        notificaciones.createNotificationChannel(NotificationChannel(CANAL, "Recordatorio de respaldo", NotificationManager.IMPORTANCE_DEFAULT))
        val abrir = contexto.packageManager.getLaunchIntentForPackage(contexto.packageName)?.putExtra("pagina", "respaldo")
        val alTocar = PendingIntent.getActivity(contexto, 1, abrir, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notificacion = Notification.Builder(contexto, CANAL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Respaldo del celular")
            .setContentText("Hace $dias días que no respaldás el celular. Tocá para respaldar.")
            .setContentIntent(alTocar)
            .setAutoCancel(true)
            .build()
        try {
            notificaciones.notify(ID_NOTIFICACION, notificacion)
        } catch (_: SecurityException) {
            // sin permiso de notificaciones
        }
        // Si sigue sin respaldar, vuelve a avisar en 3 días
        ajustes.edit().putLong("aviso", System.currentTimeMillis() + 3 * DIA).apply()
        reprogramar(contexto)
    }
}
