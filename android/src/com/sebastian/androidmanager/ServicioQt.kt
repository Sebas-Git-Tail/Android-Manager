package com.sebastian.androidmanager

import org.qtproject.qt.android.bindings.QtService

/**
 * La lógica en C++ (descargas, respaldo, servidor…) corre acá, sin ventana: al crearse, Qt carga las
 * bibliotecas y corre main() en su propio hilo. La interfaz (MainActivity) le habla por Puente.
 *
 * Al destruirse, QtService sale del bucle de Qt (main() corta los procesos que queden) y termina el
 * proceso entero: Qt no se puede volver a arrancar en el mismo proceso.
 */
class ServicioQt : QtService()
