// Respaldo en el RAID de la PC de Sebastián (desde la 1.17.0, igual que Arch-Linux-Manager 4.20.0): el respaldo del
// celular se copia primero al RAID (/mnt/raid/Respaldos/Servidor, el mismo árbol de carpetas que Respaldos del
// servidor) y después al servidor, como siempre. Todo pasa por el servidor con la misma contraseña:
//  - prender-pc.sh --estado prende la PC por WOL si estaba apagada, o la despierta si estaba en reposo, y dice cómo
//    estaba en una línea «ESTADO …»;
//  - rsync-al-raid.sh (como --rsync-path) lleva la copia hasta el rsync de la PC; los nombres viajan por el protocolo
//    (--protect-args), no por los dos shells;
//  - apagar-pc.sh --esperar-respaldos la apaga al final, SOLO si este respaldo la prendió estando apagada del todo. Ese
//    script además no la apaga si alguien la usa, y si otro equipo sigue respaldando espera a que termine.
// El orden (RAID o servidor primero) lo decide PasosRespaldo: si la PC tarda en contestar, primero el servidor.
// Si la PC no aparece o la copia al RAID falla, el respaldo se hace igual en el servidor: la PC copia los respaldos del
// servidor a su RAID todos los días, así que se pone al día sola.
package com.sebastian.androidmanager.nucleo

object RaidPc {
    const val CARPETA = "/mnt/raid/Respaldos/Servidor/"
    const val PRENDER = "/home/sebastian/Repo/Scripts/prender-pc.sh --estado"
    const val APAGAR = "/home/sebastian/Repo/Scripts/apagar-pc.sh --esperar-respaldos"
    const val RSYNC = "/home/sebastian/Repo/Scripts/rsync-al-raid.sh"

    enum class Estado { Prendida, YaPrendida, Despertada, SinRespuesta }

    /** Lo que contestó prender-pc.sh --estado (la última línea «ESTADO …»). */
    fun estado(salida: List<String>): Estado =
        when (salida.lastOrNull { it.trim().startsWith("ESTADO ") }?.trim()?.removePrefix("ESTADO ")?.trim()) {
            "prendida" -> Estado.Prendida
            "ya-prendida", "prendida-por-wol" -> Estado.YaPrendida
            "despertada" -> Estado.Despertada
            else -> Estado.SinRespuesta
        }

    /** Se copia al RAID si la PC contestó (de la forma que sea). */
    fun hayRaid(estado: Estado) = estado != Estado.SinRespuesta

    /** Se apaga al final solo si estaba apagada del todo (si estaba prendida o en reposo, queda como estaba). */
    fun seApaga(estado: Estado) = estado == Estado.Prendida

    fun aviso(estado: Estado) = when (estado) {
        Estado.Prendida -> "La PC de Sebastián estaba apagada: se prendió y se apaga cuando termine el respaldo."
        Estado.YaPrendida -> "La PC de Sebastián ya estaba prendida: queda prendida."
        Estado.Despertada -> "La PC de Sebastián estaba en reposo: se despertó y queda prendida."
        Estado.SinRespuesta -> "No se pudo prender la PC de Sebastián: esta vez el respaldo queda solo en el servidor (el RAID se pone al día solo, más tarde)."
    }

    /** La misma ruta del servidor, pero en el RAID: <carpetaRespaldos>juan/Moto/ → /mnt/raid/Respaldos/Servidor/juan/Moto/. */
    fun rutaEnRaid(rutaEnServidor: String, carpetaRespaldos: String): String =
        if (rutaEnServidor.startsWith(carpetaRespaldos)) CARPETA + rutaEnServidor.removePrefix(carpetaRespaldos) else ""

    /** Lo que contestó apagar-pc.sh, para los avisos. */
    fun avisosApagado(codigo: Int, salida: List<String>): List<String> {
        val lineas = salida.map { it.trim() }.filter { it.isNotEmpty() }
        return if (codigo == 0) lineas.map { if (it == "PC apagándose.") "La PC de Sebastián se apagó (estaba apagada antes del respaldo)." else it }
               else listOf("La PC de Sebastián queda prendida:") + lineas
    }
}
