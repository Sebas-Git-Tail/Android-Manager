package com.sebastian.comun.red

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigServidorTest {
    @Test
    fun aplicaSoloLoQueTieneFormato() {
        assertTrue(ConfigServidor.aplicar("""{"version":1,"usuario":"pepe","respaldos":"/srv/Respaldos","ip_local":"10.0.0.2",
            "ip_tailscale":"١٠٠.1.2.3","web_publica":"https://ejemplo.com"}"""))
        assertEquals("pepe", ConfigServidor.usuario)
        assertEquals("/srv/Respaldos/", ConfigServidor.carpetaRespaldos)
        assertEquals("10.0.0.2", ConfigServidor.ipsSsh()[0])
        assertEquals("100.101.213.44", ConfigServidor.ipsSsh()[1])     // dígitos árabes: no se toma
        assertTrue(ConfigServidor.aplicar("""{"version":1,"usuario":"Mal Nombre","respaldos":"/a/../b"}"""))
        assertEquals("pepe", ConfigServidor.usuario)
        assertEquals("/srv/Respaldos/", ConfigServidor.carpetaRespaldos)
        assertFalse(ConfigServidor.aplicar("""{"version":2}"""))
        // Vuelve a lo de fábrica para las otras pruebas
        ConfigServidor.aplicar("""{"version":1,"usuario":"sebastian","respaldos":"/home/sebastian/Respaldos/","ip_local":"192.168.100.14","web_publica":"https://bodrio.seb-dev.fyi"}""")
    }

    @Test
    fun huellasUnaPorNombre() {
        val l = ConfigServidor.huellasSsh(listOf("1.2.3.4", "5.6.7.8"))
        assertEquals(6, l.size)
        assertTrue(l[0].startsWith("1.2.3.4 ssh-ed25519 "))
        assertTrue(l[3].startsWith("5.6.7.8 ssh-ed25519 "))
    }
}
