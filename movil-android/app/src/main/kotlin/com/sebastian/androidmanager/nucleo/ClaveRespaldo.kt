// La clave propia del celular para los respaldos (desde la 1.18.0, igual que Arch-Linux-Manager 4.22.0): cada equipo
// entra al servidor con su clave, que solo sirve para respaldar y restaurar SU carpeta. En el servidor la clave corre
// siempre respaldo-equipos.py («la puerta»): rsync encerrado en la carpeta de la persona, solo con la carpeta del
// celular y su «.anteriores» (que solo se lee), y lo borrado o pisado va siempre a «.anteriores/<fecha>».
//
//  - El alta es automática por la web del servidor (POST /respaldo-alta/, solo en casa o por Tailscale): si la carpeta
//    es nueva queda activa; si ya existía o la huella del celular (ANDROID_ID) ya estaba, queda pendiente hasta que
//    Sebastián la apruebe, o hasta que alguien escriba la contraseña del servidor (que la aprueba en el momento).
//  - Si la persona o el celular cambian de nombre, la clave sigue apuntando a la carpeta vieja: no respalda hasta que
//    Sebastián cambie la carpeta en el servidor (así nunca se mezclan dos respaldos).
//  - Si el servidor todavía no tiene la puerta, se sigue con la contraseña como antes (plan B).
//
// Acá está lo que se arma y se lee sin Android; los procesos están en logica/AccesoRespaldo.
package com.sebastian.androidmanager.nucleo

object ClaveRespaldo {
    const val TIPO = "celular"
    const val PUERTA = "/home/sebastian/Repo/Scripts/respaldo-equipos.py"
    const val PUERTO_ALTA = 8080
    private val ANDROID_ID = Regex("^[0-9a-f]{8,64}$")

    /** Lo que contestan el alta y «estado»: ESTADO, EQUIPO, CARPETA <tipo> <ruta>, MOTIVO (o ERROR). */
    data class Respuesta(val estado: String = "", val equipo: String = "", val motivo: String = "",
                         val carpetas: Map<String, String> = emptyMap())

    fun leer(lineas: List<String>): Respuesta {
        var estado = ""; var equipo = ""; var motivo = ""
        val carpetas = LinkedHashMap<String, String>()
        for (crudo in lineas) {
            val linea = crudo.trimEnd('\r', '\n')
            when {
                linea.startsWith("ESTADO ") -> estado = linea.removePrefix("ESTADO ").trim()
                linea.startsWith("EQUIPO ") -> equipo = linea.removePrefix("EQUIPO ").trim()
                linea.startsWith("MOTIVO ") -> motivo = linea.removePrefix("MOTIVO ").trim()
                linea.startsWith("ERROR ") -> motivo = linea.removePrefix("ERROR ").trim()
                linea.startsWith("CARPETA ") -> {
                    val resto = linea.removePrefix("CARPETA ")
                    val espacio = resto.indexOf(' ')
                    if (espacio > 0) carpetas[resto.substring(0, espacio)] = resto.substring(espacio + 1)
                }
            }
        }
        return Respuesta(estado, equipo, motivo, carpetas)
    }

    fun leer(texto: String) = leer(texto.lines())

    enum class Acceso {
        /** Activa y con esta carpeta: se respalda con la clave. */
        Clave,
        /** Activa, pero con otra carpeta (cambió el nombre de la persona o del celular): no se hace nada. */
        CarpetaDistinta,
        /** Espera la aprobación de Sebastián (con la contraseña se aprueba en el momento). */
        Pendiente,
        /** Activa sin carpeta de celular, o respuesta que no se entiende: hay que pedir el alta. */
        FaltaAlta,
    }

    fun decidir(r: Respuesta, carpeta: String): Acceso {
        val suya = r.carpetas[TIPO]
        return when {
            r.estado == "activo" && suya == carpeta -> Acceso.Clave
            r.estado == "activo" && suya != null -> Acceso.CarpetaDistinta
            r.estado == "pendiente" && (suya == null || suya == carpeta) -> Acceso.Pendiente
            r.estado == "pendiente" -> Acceso.CarpetaDistinta
            else -> Acceso.FaltaAlta
        }
    }

    fun textoCarpetaDistinta(r: Respuesta, carpeta: String) =
        "Este celular respalda en «${r.carpetas[TIPO]}», pero ahora pide «$carpeta» (¿cambió el nombre de la persona o del " +
            "celular?). Avisale a Sebastián para que cambie la carpeta en el servidor (equipo ${r.equipo})."

    fun textoPendiente(r: Respuesta) =
        "Este celular espera que Sebastián lo apruebe en el servidor (${r.motivo.ifEmpty { "equipo ${r.equipo}" }}). " +
            "Si sabés la contraseña del servidor, escribila y se aprueba en el momento."

    /** «android:<ANDROID_ID>», o nada si el ID no sirve (el servidor descarta huellas raras). */
    fun huellas(androidId: String?): List<String> {
        val id = androidId?.trim()?.lowercase() ?: return emptyList()
        return if (ANDROID_ID.matches(id) && id.any { it != '0' }) listOf("android:$id") else emptyList()
    }

    /** La carpeta relativa a Respaldos/: «persona/celular». */
    fun carpeta(persona: String, celular: String) = "$persona/$celular"

    /** El pedido de alta en JSON (sin la clave privada, que nunca sale del celular: solo «tipo base64» de la pública). */
    fun pedidoAlta(clavePublica: String, nombre: String, huellas: List<String>, carpeta: String): String {
        val clave = clavePublica.trim().split(Regex("\\s+")).take(2).joinToString(" ")
        return buildString {
            append("{\"clave\":").append(json(clave))
            append(",\"plataforma\":\"android\"")
            append(",\"nombre\":").append(json(nombre))
            append(",\"huellas\":[").append(huellas.joinToString(",") { json(it) }).append(']')
            append(",\"carpetas\":{\"").append(TIPO).append("\":").append(json(carpeta)).append("}}")
        }
    }

    fun json(texto: String) = buildString {
        append('"')
        for (c in texto) when {
            c == '"' -> append("\\\"")
            c == '\\' -> append("\\\\")
            c == '\n' -> append("\\n")
            c == '\r' -> append("\\r")
            c == '\t' -> append("\\t")
            c < ' ' -> append(String.format("\\u%04x", c.code))
            else -> append(c)
        }
        append('"')
    }

    /** La puerta expande comodines en lo que se lee: «[», «]», «*» y «?» literales van como «[[]», «[]]», «[*]», «[?]». */
    fun escaparComodines(ruta: String) = buildString {
        for (c in ruta) if (c == '[' || c == ']' || c == '*' || c == '?') append('[').append(c).append(']') else append(c)
    }

    /** --backup-dir con la clave: relativo a la carpeta de la persona (la raíz que ve la puerta). */
    fun argumentoBackupDir(celular: String, version: String) = "--backup-dir=${AnalisisRsync.carpetaAnteriores(celular)}/$version"

    /** --rsync-path: «respaldo celular» (servidor) o «raid celular» (la puerta lo lleva al RAID de la PC). */
    fun rsyncPath(raid: Boolean) = "--rsync-path=${if (raid) "raid" else "respaldo"} $TIPO"

    /** Lo que se lee para «Ver qué hay»: la copia y su «.anteriores», relativas a la carpeta de la persona. */
    fun origenesListado(usuarioServidor: String, celular: String) =
        listOf("$usuarioServidor:${escaparComodines(celular)}", ":" + escaparComodines(AnalisisRsync.carpetaAnteriores(celular)))

    /** De dónde se restaura: la copia actual o una anterior, y opcionalmente una carpeta de adentro (termina en «/»). */
    fun origenRestauracion(celular: String, version: String, carpeta: String): String {
        var ruta = if (version.isEmpty()) celular else AnalisisRsync.carpetaAnteriores(celular) + "/" + version
        if (carpeta.isNotEmpty()) ruta += "/$carpeta"
        return escaparComodines(ruta) + "/"
    }
}
