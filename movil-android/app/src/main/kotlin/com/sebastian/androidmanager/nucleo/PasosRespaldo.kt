// El orden de un respaldo del celular (desde la 1.18.1, igual que Arch-Linux-Manager 4.24.1). Solo decide qué sigue;
// quien lo hace es logica/Respaldo.
//
//  - Si la PC de Sebastián contesta enseguida: RAID → servidor.
//  - Si tarda (está apagada o en reposo): servidor → RAID. La PC se va prendiendo mientras tanto, así nadie espera varios
//    minutos para tener su respaldo. Una vez hecha la copia del servidor el respaldo cuenta como hecho, aunque se cancele
//    la espera o falle la segunda copia.
//  - Al final se apaga la PC, solo si este respaldo la prendió estando apagada del todo (RaidPc.seApaga).
package com.sebastian.androidmanager.nucleo

/** [conPc]: se pidió prender la PC. [hayRutaRaid]: este respaldo tiene una carpeta en el RAID. */
class PasosRespaldo(private val conPc: Boolean, private val hayRutaRaid: Boolean) {
    enum class Paso { BuscarPc, Raid, Servidor, EsperarPc, ApagarPc, Fin }

    var paso = if (conPc) Paso.BuscarPc else Paso.Servidor; private set
    /** Se pidió prender la PC y todavía no contestó. */
    var pcEnCamino = conPc; private set
    var estadoPc = RaidPc.Estado.SinRespuesta; private set
    /** Cómo terminó la copia del servidor (0, 23 o 24), o null si todavía no está hecha. */
    var codigoServidor: Int? = null; private set
    private var raidIntentado = false
    /** La copia del RAID también se hizo. */
    var raidHecho = false; private set
    private var apagarIgual = false

    private val raidPosible get() = hayRutaRaid && RaidPc.hayRaid(estadoPc)

    // Estas funciones devuelven el paso que hay que empezar, o null si no cambia nada

    /** La PC no contestó enseguida: se empieza por el servidor. */
    fun pcTarda(): Paso? = if (paso == Paso.BuscarPc) ir(Paso.Servidor) else null

    fun pcContesto(estado: RaidPc.Estado): Paso? {
        estadoPc = estado
        pcEnCamino = false
        return when (paso) {
            Paso.BuscarPc -> ir(if (raidPosible) Paso.Raid else Paso.Servidor)
            Paso.EsperarPc -> if (raidPosible) ir(Paso.Raid) else cerrar()
            else -> null      // se está copiando al servidor: el RAID va cuando termine
        }
    }

    /** Terminó la copia en curso. [cortada]: se canceló o la cortó el sistema. */
    fun terminoCopia(codigo: Int, cortada: Boolean): Paso {
        if (paso == Paso.Raid) {
            raidIntentado = true
            raidHecho = !cortada && termino(codigo)
            return if (cortada || codigoServidor != null) cerrar() else ir(Paso.Servidor)
        }
        // 23 y 24: se copió todo menos algunos archivos que no se pudieron leer o que desaparecieron
        if (cortada || !termino(codigo)) return cerrar()
        codigoServidor = codigo
        return when {
            raidIntentado || !conPc -> cerrar()
            pcEnCamino -> ir(Paso.EsperarPc)
            raidPosible -> ir(Paso.Raid)
            else -> cerrar()
        }
    }

    /** Cancelar mientras solo se espera a la PC (si hay una copia en curso, se corta y sigue en [terminoCopia]). */
    fun cancelar(): Paso? = if (paso == Paso.BuscarPc || paso == Paso.EsperarPc) cerrar() else null

    fun terminoApagado(): Paso = ir(Paso.Fin)

    /** Un respaldo anterior, cancelado, había prendido la PC: la apaga este cuando termine. */
    fun heredarApagado() {
        apagarIgual = true
    }

    private fun ir(siguiente: Paso): Paso {
        paso = siguiente
        return siguiente
    }

    private fun cerrar() = ir(if (!pcEnCamino && (RaidPc.seApaga(estadoPc) || apagarIgual)) Paso.ApagarPc else Paso.Fin)

    companion object {
        fun termino(codigo: Int) = codigo == 0 || codigo == 23 || codigo == 24
    }
}
