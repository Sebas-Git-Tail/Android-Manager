// Lectura de los ajustes que guardaba la versión Qt con QSettings en formato INI (files/Android-Manager.ini y el
// .conf de QSettings()): nombres del respaldo, fecha del último, destino confirmado, sección Servidor, yt-dlp, «Bajar
// con el servidor». Se lee una sola vez, al pasar a Kotlin (Ajustes.kt), para que nadie pierda lo que tenía.
//
// El formato es el de QSettings::IniFormat de Qt 6: [sección], claves con %XX, valores en UTF-8 con escapes estilo C
// (\0 octal, \xHH, \", \\…) y entre comillas si tienen comas o punto y coma. Las fechas van como
// @DateTime(<QDataStream escapado>): tipo (16), nulo, día juliano (qint64), milisegundos del día (quint32) y huso.
package com.sebastian.androidmanager.nucleo

import java.net.URLDecoder
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.JulianFields

object AjustesIni {
    /** «sección/clave» → valor (sin escapes). Las de [General] van sin sección. */
    fun leer(texto: String): Map<String, String> {
        val valores = LinkedHashMap<String, String>()
        var seccion = ""
        for (crudo in texto.lines()) {
            val l = crudo.trim()
            if (l.isEmpty() || l.startsWith(";") || l.startsWith("#")) continue
            if (l.startsWith("[") && l.endsWith("]")) {
                seccion = decodificarClave(l.substring(1, l.length - 1)).let { if (it.equals("General", ignoreCase = true)) "" else it }
                continue
            }
            val igual = l.indexOf('=')
            if (igual <= 0) continue
            // Qt escribe «respaldo/nombre» como [respaldo] nombre=…, pero también lee «respaldo\nombre» en [General]
            val clave = decodificarClave(l.substring(0, igual).trim()).replace('\\', '/')
            valores[if (seccion.isEmpty()) clave else "$seccion/$clave"] = desescapar(l.substring(igual + 1).trim())
        }
        return valores
    }

    private fun decodificarClave(clave: String): String =
        runCatching { URLDecoder.decode(clave.replace("+", "%2B"), "UTF-8") }.getOrDefault(clave)

    /** Como iniUnescapedStringList de Qt, para un solo valor: comillas, \0 octal, \xHH y los escapes de C. */
    fun desescapar(valor: String): String {
        val salida = StringBuilder()
        var i = 0
        var entreComillas = false
        while (i < valor.length) {
            val c = valor[i]
            when {
                c == '"' -> { entreComillas = !entreComillas; i++ }
                c == '\\' && i + 1 < valor.length -> {
                    val e = valor[i + 1]
                    i += 2
                    when (e) {
                        'a' -> salida.append('\u0007')
                        'b' -> salida.append('\b')
                        'f' -> salida.append('\u000C')
                        'n' -> salida.append('\n')
                        'r' -> salida.append('\r')
                        't' -> salida.append('\t')
                        'v' -> salida.append('\u000B')
                        'x' -> {
                            var n = 0
                            var digitos = 0
                            while (i < valor.length && Character.digit(valor[i], 16) >= 0) {
                                n = n * 16 + Character.digit(valor[i], 16); i++; digitos++
                            }
                            if (digitos > 0) salida.append(n.toChar())
                        }
                        in '0'..'7' -> {
                            var n = e - '0'
                            while (i < valor.length && valor[i] in '0'..'7') { n = n * 8 + (valor[i] - '0'); i++ }
                            salida.append(n.toChar())
                        }
                        else -> salida.append(e)       // \" \' \\ \? y lo que venga
                    }
                }
                else -> { salida.append(c); i++ }
            }
        }
        return salida.toString()
    }

    /** Un valor @DateTime(...) de QSettings, en milisegundos desde 1970; null si no es una fecha. */
    fun fecha(valor: String, huso: ZoneId = ZoneId.systemDefault()): Long? {
        if (!valor.startsWith("@DateTime(") || !valor.endsWith(")")) return null
        val b = valor.substring("@DateTime(".length, valor.length - 1).map { (it.code and 0xFF) }
        if (b.size < 18) return null
        fun numero(desde: Int, largo: Int): Long = (desde until desde + largo).fold(0L) { n, k -> (n shl 8) or b[k].toLong() }
        if (numero(0, 4) != 16L || b[4] != 0) return null      // tipo QDateTime y no nulo
        val dia = numero(5, 8)
        val ms = numero(13, 4)
        if (ms < 0 || ms >= 24L * 3600 * 1000) return null
        val fecha = runCatching { LocalDate.EPOCH.with(JulianFields.JULIAN_DAY, dia) }.getOrNull() ?: return null
        val cuando = fecha.atTime(LocalTime.ofNanoOfDay(ms * 1_000_000))
        val zona: ZoneId = when (b[17]) {
            1 -> ZoneOffset.UTC
            2 -> if (b.size >= 22) ZoneOffset.ofTotalSeconds(numero(18, 4).toInt()) else huso
            else -> huso                 // hora local (o un huso con nombre: casi siempre el del celular)
        }
        return cuando.atZone(zona).toInstant().toEpochMilli()
    }
}
