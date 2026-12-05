package com.sebastian.androidmanager

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File

// Lo que la interfaz le pide a Android: abrir un archivo o un enlace, el portapapeles y las miniaturas.

/** Abre un archivo descargado con la app que corresponda (reproductor de video o de música). */
fun abrirArchivo(contexto: Context, ruta: String) {
    val archivo = File(ruta)
    if (ruta.isEmpty() || !archivo.exists()) {
        Estado.avisar("Ese archivo ya no está en el celular.")
        return
    }
    val extension = archivo.extension.lowercase()
    val tipo = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
        ?: if (extension in setOf("mkv", "webm", "mp4")) "video/*" else "audio/*"
    // El proveedor «.abrir» (res/xml/archivos_abiertos.xml) comparte cualquier archivo del almacenamiento
    val uri = FileProvider.getUriForFile(contexto, contexto.packageName + ".abrir", archivo)
    val intento = Intent(Intent.ACTION_VIEW).setDataAndType(uri, tipo).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        contexto.startActivity(intento)
    } catch (e: ActivityNotFoundException) {
        Estado.avisar("No hay ninguna app para abrir ese archivo.")
    }
}

fun abrirEnlace(contexto: Context, url: String) {
    try {
        contexto.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: ActivityNotFoundException) {
        Estado.avisar("No hay ningún navegador para abrir el enlace.")
    }
}

fun textoDelPortapapeles(contexto: Context): String {
    val portapapeles = contexto.getSystemService(ClipboardManager::class.java) ?: return ""
    val clip = portapapeles.primaryClip ?: return ""
    return (0 until clip.itemCount).joinToString("\n") { clip.getItemAt(it).coerceToText(contexto).toString() }.trim()
}

fun copiar(contexto: Context, texto: String) {
    contexto.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Android-Manager", texto))
}

/** Miniatura chica de lo descargado (viene como «file:///…»). */
fun cargarMiniatura(url: String, alto: Int): Bitmap? {
    val ruta = Uri.parse(url).path ?: return null
    val opciones = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(ruta, opciones)
    if (opciones.outHeight <= 0)
        return null
    var muestra = 1
    while (opciones.outHeight / (muestra * 2) >= alto)
        muestra *= 2
    return BitmapFactory.decodeFile(ruta, BitmapFactory.Options().apply { inSampleSize = muestra })
}
