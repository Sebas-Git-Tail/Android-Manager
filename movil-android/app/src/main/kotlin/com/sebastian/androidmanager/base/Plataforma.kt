// Lo que la lógica le pide a Android: el permiso de acceso a todos los archivos, el nombre del celular, avisarle a la
// galería de un archivo nuevo, el servicio en primer plano y el recordatorio de respaldo.
package com.sebastian.androidmanager.base

import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings

object Plataforma {
    lateinit var contexto: Context
        private set

    fun iniciar(c: Context) {
        contexto = c.applicationContext
    }

    fun tieneAccesoArchivos(): Boolean = Environment.isExternalStorageManager()

    /** Abre la pantalla de Ajustes donde se da el acceso a todos los archivos. */
    fun pedirAccesoArchivos() {
        val intento = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + contexto.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { contexto.startActivity(intento) }
    }

    /** El nombre que el dueño le puso al celular en Ajustes (o el modelo). */
    fun nombreDispositivo(): String {
        val nombre = runCatching { Settings.Global.getString(contexto.contentResolver, "device_name") }.getOrNull()?.trim()
        return if (!nombre.isNullOrEmpty()) nombre else Build.MODEL
    }

    /** El ANDROID_ID (por app y por clave de firma; cambia si se restablece el celular): la huella del alta de respaldos. */
    fun idEquipo(): String =
        runCatching { Settings.Secure.getString(contexto.contentResolver, Settings.Secure.ANDROID_ID) }.getOrNull() ?: ""

    /** Que la galería y los reproductores vean el archivo (o dejen de verlo, si se borró). */
    fun avisarArchivoNuevo(ruta: String) {
        MediaScannerConnection.scanFile(contexto, arrayOf(ruta), null, null)
    }
}
