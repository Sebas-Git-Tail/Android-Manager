// Lo que la sección Minecraft lee de las respuestas del servidor (los mismos eventos que la ventana de Linux:
// SERVIDOR, JUGADORES, PLUGIN…) y cómo arma los pedidos.
package com.sebastian.androidmanager.nucleo

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Base64

object AnalisisMinecraft {
    /** «PALABRA resto» → (PALABRA, resto). */
    fun partir(linea: String): Pair<String, String> {
        val espacio = linea.indexOf(' ')
        return if (espacio < 0) linea to "" else linea.substring(0, espacio) to linea.substring(espacio + 1)
    }

    /**
     * Los argumentos viajan en base64, separados por saltos de línea: así pasan nombres con espacios y comandos con
     * comillas sin que nadie los interprete (acciones-servidor.sh los decodifica): «minecraft <base64>».
     */
    fun pedido(argumentos: List<String>) =
        "minecraft " + Base64.getEncoder().encodeToString(argumentos.joinToString("\n").toByteArray(Charsets.UTF_8))

    /** La primera palabra de un pedido («iniciar», «pc-prender»…). */
    fun accionDe(pedido: String): String {
        val partes = pedido.split(' ')
        if (partes[0] != "minecraft") return pedido
        val datos = runCatching { Base64.getMimeDecoder().decode(partes.getOrElse(1) { "" }) }.getOrDefault(ByteArray(0))
        return String(datos, Charsets.UTF_8).substringBefore('\n')
    }

    /** «Amigos/26.1.2/SMP-1» → «SMP-1 (Amigos)». */
    fun etiqueta(servidor: String): String {
        val barra = servidor.indexOf('/')
        return if (barra < 0) servidor else "${servidor.substringAfterLast('/')} (${servidor.substring(0, barra)})"
    }

    /**
     * SERVIDOR estado<tab>nombre<tab>tipo<tab>versión<tab>tamaño<tab>último uso<tab>RAM<tab>jar (lo de después de
     * «SERVIDOR ») → lo que muestra la lista; null si la línea está incompleta.
     */
    fun servidor(resto: String, hoy: LocalDate = LocalDate.now()): Map<String, Any?>? {
        val c = resto.split('\t')
        if (c.size < 8) return null
        var ultimo = c[5]
        val fecha = runCatching { LocalDate.parse(ultimo) }.getOrNull()
        if (fecha != null)
            ultimo = if (fecha == hoy) "hoy" else fecha.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
        val nombre = c[1]
        return mapOf(
            "nombre" to nombre,
            "titulo" to nombre.substringAfterLast('/'),
            "grupo" to (if ('/' in nombre) nombre.substringBefore('/') else ""),
            "encendido" to (c[0] == "ENCENDIDO"),
            // paper|forge|fabric|vanilla (Fabric y Vanilla desde Arch-Linux-Manager 4.14.0)
            "tipo" to (if (c[2].isEmpty()) "Paper" else c[2].take(1).uppercase() + c[2].drop(1)),
            "version" to c[3], "mundo" to c[4], "ultimo" to ultimo, "ram" to c[6], "jar" to c[7],
        )
    }

    /** JUGADORES conectados<tab>máximo<tab>nombre,nombre… → (conectados, texto). */
    fun jugadores(resto: String): Pair<Int, String>? {
        val c = resto.split('\t')
        if (c.size < 3) return null
        val conectados = c[0].trim().toIntOrNull() ?: 0
        val nombres = c[2].split(',').filter { it.isNotEmpty() }
        if (conectados == 0)
            return 0 to "Nadie conectado (entran hasta ${c[1]})."
        var lista = nombres.joinToString(", ")
        if (nombres.size < conectados)
            lista += (if (lista.isEmpty()) "" else " ") + "y ${conectados - nombres.size} más"
        return conectados to "Conectados ($conectados de ${c[1]}): $lista"
    }

    /** PLUGIN archivo<tab>nombre<tab>versión<tab>nueva<tab>estado<tab>… */
    fun plugin(resto: String): Map<String, Any?>? {
        val c = resto.split('\t')
        if (c.size < 5) return null
        return mapOf("archivo" to c[0], "nombre" to c[1], "version" to c[2], "nueva" to c[3], "estado" to c[4])
    }
}
