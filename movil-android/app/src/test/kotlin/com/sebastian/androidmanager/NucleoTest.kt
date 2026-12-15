// Pruebas de lo que la app lee y arma sin Android (lo mismo que tests/tst_analisis.cpp de la versión C++): salida de
// rsync (respaldo, versiones, restaurar), respuestas del servidor de descargas, Minecraft, historial de descargas, y
// además los ajustes que dejó la versión Qt (QSettings) y la elección de pistas de yt-dlp.
package com.sebastian.androidmanager

import com.sebastian.androidmanager.nucleo.AjustesIni
import com.sebastian.androidmanager.nucleo.AnalisisMinecraft
import com.sebastian.androidmanager.nucleo.AnalisisRsync
import com.sebastian.androidmanager.nucleo.ClaveRespaldo
import com.sebastian.androidmanager.nucleo.Eleccion
import com.sebastian.androidmanager.nucleo.HistorialDescargas
import com.sebastian.androidmanager.nucleo.OfertaVideo
import com.sebastian.androidmanager.nucleo.OpcionesPistas
import com.sebastian.androidmanager.nucleo.PasosRespaldo
import com.sebastian.androidmanager.nucleo.PasosRespaldo.Paso
import com.sebastian.androidmanager.nucleo.RaidPc
import com.sebastian.androidmanager.nucleo.TrabajoServidor
import com.sebastian.androidmanager.nucleo.argumentosEleccion
import com.sebastian.androidmanager.nucleo.explicarFallo
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Base64

class NucleoTest {
    // ── RAID de la PC ──
    @Test fun raidEstado() {
        assertEquals(RaidPc.Estado.Prendida, RaidPc.estado(listOf("Magic packet enviado; esperando SSH…", "PC prendida y con SSH (≈25 s).", "ESTADO prendida")))
        assertEquals(RaidPc.Estado.YaPrendida, RaidPc.estado(listOf("ESTADO ya-prendida")))
        assertEquals(RaidPc.Estado.YaPrendida, RaidPc.estado(listOf("ESTADO prendida-por-wol")))
        assertEquals(RaidPc.Estado.Despertada, RaidPc.estado(listOf("ESTADO despertada")))
        assertEquals(RaidPc.Estado.SinRespuesta, RaidPc.estado(listOf("ESTADO sin-respuesta")))
        assertEquals(RaidPc.Estado.SinRespuesta, RaidPc.estado(emptyList()))
        assertEquals(RaidPc.Estado.SinRespuesta, RaidPc.estado(listOf("prendida")))
        // Solo se apaga si estaba apagada del todo
        assertTrue(RaidPc.seApaga(RaidPc.Estado.Prendida))
        for (e in listOf(RaidPc.Estado.YaPrendida, RaidPc.Estado.Despertada, RaidPc.Estado.SinRespuesta)) assertFalse(RaidPc.seApaga(e))
        assertFalse(RaidPc.hayRaid(RaidPc.Estado.SinRespuesta))
        assertTrue(RaidPc.hayRaid(RaidPc.Estado.Despertada))
    }

    @Test fun raidRutaYApagado() {
        assertEquals("/mnt/raid/Respaldos/Servidor/carina/Galaxy S22/",
            RaidPc.rutaEnRaid("/home/sebastian/Respaldos/carina/Galaxy S22/", "/home/sebastian/Respaldos/"))
        assertEquals("", RaidPc.rutaEnRaid("/otra/carina/x/", "/home/sebastian/Respaldos/"))
        assertEquals(listOf("La PC de Sebastián se apagó (estaba apagada antes del respaldo)."), RaidPc.avisosApagado(0, listOf("PC apagándose.", "")))
        assertEquals(listOf("Se está copiando otro respaldo: la PC se apaga sola cuando termine."),
            RaidPc.avisosApagado(0, listOf("Se está copiando otro respaldo: la PC se apaga sola cuando termine.")))
        assertEquals(listOf("La PC de Sebastián queda prendida:", "No la apago: alguien la está usando:", "- Steam abierto"),
            RaidPc.avisosApagado(3, listOf("No la apago: alguien la está usando:", "  - Steam abierto")))
    }

    // ── El orden del respaldo: RAID y servidor ──
    private fun pasos() = PasosRespaldo(conPc = true, hayRutaRaid = true)

    @Test fun ordenConLaPcPrendida() {
        val p = pasos()
        assertEquals(Paso.Raid, p.pcContesto(RaidPc.Estado.YaPrendida))
        assertNull(p.pcTarda())                                         // el reloj ya no cambia nada
        assertEquals(Paso.Servidor, p.terminoCopia(12, false))          // si falla el RAID, igual va al servidor
        assertEquals(Paso.Fin, p.terminoCopia(0, false))                // ya estaba prendida: no se apaga
        assertEquals(0, p.codigoServidor)
        assertFalse(p.raidHecho)
    }

    @Test fun ordenConLaPcApagada() {
        val p = pasos()
        assertEquals(Paso.Servidor, p.pcTarda())
        assertEquals(Paso.EsperarPc, p.terminoCopia(23, false))
        assertEquals(Paso.Raid, p.pcContesto(RaidPc.Estado.Prendida))
        assertEquals(Paso.ApagarPc, p.terminoCopia(12, false))          // el RAID falló: el del servidor sigue valiendo
        assertEquals(23, p.codigoServidor)
        assertEquals(Paso.Fin, p.terminoApagado())
    }

    @Test fun ordenSiLaPcContestaDuranteLaCopiaDelServidor() {
        val p = pasos()
        p.pcTarda()
        assertNull(p.pcContesto(RaidPc.Estado.Despertada))              // sigue con el servidor
        assertEquals(Paso.Raid, p.terminoCopia(0, false))
        assertEquals(Paso.Fin, p.terminoCopia(0, false))                // estaba en reposo: queda prendida
        assertTrue(p.raidHecho)
    }

    @Test fun ordenSiLaPcNoAparece() {
        val p = pasos()
        p.pcTarda()
        assertEquals(Paso.EsperarPc, p.terminoCopia(0, false))
        assertEquals(Paso.Fin, p.pcContesto(RaidPc.Estado.SinRespuesta))
        assertEquals(0, p.codigoServidor)
        assertEquals(Paso.Servidor, pasos().pcContesto(RaidPc.Estado.SinRespuesta))
        // Contestó, pero este respaldo no tiene carpeta en el RAID
        assertEquals(Paso.Servidor, PasosRespaldo(conPc = true, hayRutaRaid = false).pcContesto(RaidPc.Estado.YaPrendida))
    }

    @Test fun cancelarElRespaldo() {
        // Esperando a la PC: el respaldo ya está en el servidor
        val esperando = pasos().apply { pcTarda(); terminoCopia(0, false) }
        assertEquals(Paso.Fin, esperando.cancelar())
        assertEquals(0, esperando.codigoServidor)
        assertTrue(esperando.pcEnCamino)                                // si se prende después, hay que apagarla
        // Antes de copiar nada, o en medio de la copia del servidor: no hay respaldo
        val buscando = pasos()
        assertEquals(Paso.Fin, buscando.cancelar())
        assertNull(buscando.codigoServidor)
        val copiando = pasos().apply { pcTarda() }
        assertNull(copiando.cancelar())                                 // primero se corta la copia
        assertEquals(Paso.Fin, copiando.terminoCopia(0, true))
        assertNull(copiando.codigoServidor)
        // En medio de la segunda copia: vale el del servidor y se apaga la PC
        val segunda = pasos().apply { pcTarda(); terminoCopia(0, false); pcContesto(RaidPc.Estado.Prendida) }
        assertNull(segunda.cancelar())
        assertEquals(Paso.ApagarPc, segunda.terminoCopia(143, true))
        assertEquals(0, segunda.codigoServidor)
        // En medio de la primera copia al RAID: cancelado, sin seguir con el servidor
        val primera = pasos().apply { pcContesto(RaidPc.Estado.YaPrendida) }
        assertEquals(Paso.Fin, primera.terminoCopia(143, true))
        assertNull(primera.codigoServidor)
    }

    @Test fun elServidorFallaOEsSinPc() {
        val falla = pasos().apply { pcTarda(); pcContesto(RaidPc.Estado.Prendida) }
        assertEquals(Paso.ApagarPc, falla.terminoCopia(12, false))      // falló, pero la PC se apaga igual
        assertNull(falla.codigoServidor)
        // Una simulación o restaurar: solo el servidor
        assertEquals(Paso.Fin, PasosRespaldo(conPc = false, hayRutaRaid = false).terminoCopia(0, false))
        // La PC la había prendido un respaldo cancelado antes: la apaga este
        val hereda = pasos().apply { pcContesto(RaidPc.Estado.YaPrendida); heredarApagado(); terminoCopia(0, false) }
        assertEquals(Paso.ApagarPc, hereda.terminoCopia(0, false))
    }

    // ── rsync ──
    @Test fun porcentaje() {
        assertEquals(99, AnalisisRsync.porcentaje("2.00MB  99%  2.00GB/s 0:00:01 (xfr#1, to-chk=0/3)"))
        assertEquals(100, AnalisisRsync.porcentaje("13B 100%   8,00KB/s    0:00:00"))
        assertEquals(-1, AnalisisRsync.porcentaje("99% seguro.txt"))      // un archivo, no el avance
        assertEquals(-1, AnalisisRsync.porcentaje("DCIM/foto 50% .jpg"))
        assertEquals(-1, AnalisisRsync.porcentaje(""))
    }

    @Test fun lineas() {
        assertTrue(AnalisisRsync.esPasoAAnteriores("backed up DCIM/a.jpg to ../Galaxy S22.anteriores/2026-11-26_11-00/DCIM/a.jpg"))
        assertFalse(AnalisisRsync.esPasoAAnteriores("DCIM/backed up.jpg"))
        assertTrue(AnalisisRsync.esEncabezado("sending incremental file list"))
        assertTrue(AnalisisRsync.esEncabezado("receiving incremental file list"))
        assertTrue(AnalisisRsync.esEncabezado("sent 1,234 bytes  received 56 bytes"))
        assertTrue(AnalisisRsync.esEncabezado("./"))
        assertFalse(AnalisisRsync.esEncabezado("DCIM/a.jpg"))
    }

    @Test fun versiones() {
        val cuando = LocalDateTime.of(2026, 11, 26, 9, 5, 33)
        assertEquals("2026-11-26_09-05", AnalisisRsync.nombreVersion(cuando))
        assertTrue(AnalisisRsync.esNombreVersion("2026-11-26_09-05"))
        assertFalse(AnalisisRsync.esNombreVersion("2026-11-26"))
        assertFalse(AnalisisRsync.esNombreVersion("../2026-11-26_09-05"))
        assertEquals("26/11/2026 09:05", AnalisisRsync.textoVersion("2026-11-26_09-05"))
        assertEquals("", AnalisisRsync.textoVersion("cualquiera"))
        assertEquals("Galaxy S22.anteriores", AnalisisRsync.carpetaAnteriores("Galaxy S22"))
        // Relativo a la carpeta del respaldo: queda al lado, fuera de lo que limpia --delete
        assertEquals("--backup-dir=../Galaxy S22.anteriores/2026-11-26_09-05", AnalisisRsync.argumentoBackupDir("Galaxy S22", cuando))
    }

    @Test fun limpiezaDeVersiones() {
        val r = AnalisisRsync.rsyncPathConLimpieza("/home/sebastian/Respaldos/juan/")
        assertTrue(r.startsWith("find '/home/sebastian/Respaldos/juan' -mindepth 2 -maxdepth 2 -type d"))
        assertTrue("-path '*.anteriores/*'" in r)
        assertTrue("-mtime +30" in r)
        assertTrue(r.endsWith("; rsync"))
        // Nada que el shell pueda interpretar: sin limpieza (el respaldo se hace igual)
        assertEquals("", AnalisisRsync.rsyncPathConLimpieza("/home/x/Respaldos/ju'an/"))
        assertEquals("", AnalisisRsync.rsyncPathConLimpieza("/home/x/Respaldos/\$(rm)/"))
        assertEquals("", AnalisisRsync.rsyncPathConLimpieza("/home/x/../"))
        assertEquals("", AnalisisRsync.rsyncPathConLimpieza("Respaldos/juan/"))
        assertEquals("", AnalisisRsync.rsyncPathConLimpieza("/home/x/Respaldos/juan/", 0))
    }

    @Test fun filtros() {
        assertEquals("Cel \\[2]\\*\\?", AnalisisRsync.escaparPatron("Cel [2]*?"))
        val f = AnalisisRsync.filtrosListado("Galaxy S22")
        assertEquals("--include=/Galaxy S22/", f.first())
        assertTrue("--include=/Galaxy S22.anteriores/*/*/" in f)
        assertEquals("--exclude=*", f.last())
    }

    @Test fun listado() {
        // Lo que devolvió rsync --list-only en la prueba real (rsync 3.5.2)
        val lineas = listOf(
            "drwxr-xr-x             62 2026/11/26 22:51:05 .",
            "drwxr-xr-x             32 2026/11/26 22:51:19 Galaxy S22.anteriores",
            "drwxr-xr-x             38 2026/11/26 22:51:05 Galaxy S22.anteriores/2026-11-26_11-00",
            "drwxr-xr-x             10 2026/11/26 22:51:05 Galaxy S22.anteriores/2026-11-26_11-00/DCIM",
            "drwxr-xr-x          4,096 2026/11/27 08:00:00 Galaxy S22.anteriores/2026-11-27_08-00",
            "drwxr-xr-x          4.096 2026/11/27 08:00:00 Galaxy S22.anteriores/no-es-version",
            "drwxr-xr-x             22 2026/11/26 22:51:05 Galaxy S22",
            "drwxr-xr-x             20 2026/11/26 22:51:19 Galaxy S22/DCIM",
            "drwxr-xr-x             12 2026/11/26 22:51:05 Galaxy S22/Música",
            "drwxr-xr-x             12 2026/11/26 22:51:05 Galaxy S22/Con espacios y ñ",
            "-rw-r--r--              5 2026/11/26 22:51:05 Galaxy S22/suelto.txt",
            "drwxr-xr-x             12 2026/11/26 22:51:05 Otro celular/DCIM",
            "rsync: algo raro",
        )
        val e = AnalisisRsync.entradaListado(lineas[9])
        assertNotNull(e)
        assertTrue(e!!.carpeta)
        assertEquals("Galaxy S22/Con espacios y ñ", e.ruta)
        assertNull(AnalisisRsync.entradaListado("rsync: algo raro"))

        val o = AnalisisRsync.opcionesRestauracion(lineas, "Galaxy S22")
        assertTrue(o.hayRespaldo)
        assertEquals(listOf("Con espacios y ñ", "DCIM", "Música"), o.carpetasActual)
        assertEquals(listOf("2026-11-27_08-00", "2026-11-26_11-00"), o.versiones)
        assertEquals(listOf("DCIM"), o.carpetasVersion["2026-11-26_11-00"])
        assertTrue(o.carpetasVersion["2026-11-27_08-00"].orEmpty().isEmpty())

        assertFalse(AnalisisRsync.opcionesRestauracion(lineas, "Nada").hayRespaldo)
    }

    // ── Servidor de descargas ──
    @Test fun estadoRemoto() {
        val json = """{"estado": "descargando", "actual": "Video.mkv", "item": "2 de 3", "porcentaje": 40,
            "urls": [{"url": "u1", "estado": "listo"}, {"url": "u2", "estado": "error", "error": "Privado"},
                     {"url": "u3", "estado": "parcial", "error": "Uno falló"}, {"url": "u4", "estado": "descargando"}],
            "carpetas": [{"nombre": "Canal", "archivos": [{"nombre": "Video.mkv", "tamano": 1234, "miniatura": true},
                                                          {"nombre": "", "tamano": 1}]},
                         {"nombre": "Otro", "archivos": [{"nombre": "b.opus", "tamano": 5.0}]}]}"""
        val e = TrabajoServidor.leer(JSONObject(json))
        assertEquals("descargando", e.estado)
        assertEquals("Video.mkv", e.actual)
        assertEquals("2 de 3", e.item)
        assertEquals(40, e.porcentaje)
        assertEquals(3, e.hechasUrls)
        assertEquals(1, e.sinTerminar)
        assertEquals(2, e.fallidas.size)
        assertEquals("u2", e.fallidas[0].url)
        assertEquals("Privado", e.fallidas[0].error)
        assertEquals(2, e.archivos.size)     // el de nombre vacío no cuenta
        assertEquals("Canal", e.archivos[0].carpeta)
        assertEquals(1234L, e.archivos[0].tamano)
        assertTrue(e.archivos[0].miniatura)
        assertFalse(e.archivos[1].miniatura)

        val vacio = TrabajoServidor.leer(JSONObject())
        assertTrue(vacio.estado.isEmpty())
        assertEquals(0, vacio.hechasUrls)
        assertTrue(vacio.archivos.isEmpty())
    }

    @Test fun terminadoYNombres() {
        for (e in listOf("listo", "error", "cancelado", "perdido")) assertTrue(TrabajoServidor.terminado(e))
        assertFalse(TrabajoServidor.terminado("en cola"))
        assertFalse(TrabajoServidor.terminado("descargando"))
        assertEquals("¿Qué_ «Hola»_ a_b_c_.mkv", TrabajoServidor.nombreSeguro("¿Qué? «Hola»: a/b|c*.mkv"))
        assertEquals("_", TrabajoServidor.nombreSeguro(".."))
        assertEquals("_", TrabajoServidor.nombreSeguro("  "))
    }

    // ── Minecraft ──
    @Test fun minecraftServidor() {
        val hoy = LocalDate.of(2026, 11, 26)
        val s = AnalisisMinecraft.servidor("ENCENDIDO\tAmigos/26.1.2/SMP-1\tfabric\t26.1.2\t1.2 GB\t2026-11-26\t4\tfabric.jar", hoy)
        assertNotNull(s)
        assertEquals("SMP-1", s!!["titulo"])
        assertEquals("Amigos", s["grupo"])
        assertEquals("Fabric", s["tipo"])
        assertEquals("hoy", s["ultimo"])
        assertEquals(true, s["encendido"])
        val viejo = AnalisisMinecraft.servidor("APAGADO\tSuelto\t\t1.21\t3 GB\t2026-01-02\t2\tpaper.jar", hoy)
        assertNotNull(viejo)
        assertEquals("Paper", viejo!!["tipo"])     // sin tipo: los viejos
        assertEquals("", viejo["grupo"])
        assertEquals("02/01/2026", viejo["ultimo"])
        assertEquals(false, viejo["encendido"])
        assertNull(AnalisisMinecraft.servidor("ENCENDIDO\tincompleto"))
    }

    @Test fun minecraftJugadoresYPlugins() {
        var j = AnalisisMinecraft.jugadores("0\t20\t")
        assertEquals(0 to "Nadie conectado (entran hasta 20).", j)
        j = AnalisisMinecraft.jugadores("3\t20\tAna,Beto")
        assertEquals(3 to "Conectados (3 de 20): Ana, Beto y 1 más", j)
        assertNull(AnalisisMinecraft.jugadores("3\t20"))

        val p = AnalisisMinecraft.plugin("EssentialsX.jar\tEssentialsX\t2.20\t2.21\tNUEVA\textra")
        assertNotNull(p)
        assertEquals("NUEVA", p!!["estado"])
        assertEquals("2.21", p["nueva"])
        assertNull(AnalisisMinecraft.plugin("a\tb"))
    }

    @Test fun minecraftPedidos() {
        val pedido = AnalisisMinecraft.pedido(listOf("comando", "26.1.2 Claudia", "say «hola» 'che'"))
        assertTrue(pedido.startsWith("minecraft "))
        assertEquals("comando\n26.1.2 Claudia\nsay «hola» 'che'", String(Base64.getDecoder().decode(pedido.substring(10)), Charsets.UTF_8))
        assertEquals("comando", AnalisisMinecraft.accionDe(pedido))
        assertEquals("pc-prender", AnalisisMinecraft.accionDe("pc-prender"))
        assertEquals("LINEA" to "hola mundo", AnalisisMinecraft.partir("LINEA hola mundo"))
        assertEquals("LATIDO" to "", AnalisisMinecraft.partir("LATIDO"))
        assertEquals("SMP-1 (Amigos)", AnalisisMinecraft.etiqueta("Amigos/26.1.2/SMP-1"))
        assertEquals("Suelto", AnalisisMinecraft.etiqueta("Suelto"))
    }

    // ── Historial de descargas ──
    @Test fun historial() {
        val h = HistorialDescargas.Historial(
            entradas = listOf(
                HistorialDescargas.Entrada("Video", "/sdcard/Movies/Yt-dlp/Canal/Video.mkv", "/datos/miniaturas-videos/1-1.jpg"),
                HistorialDescargas.Entrada("Artista — Tema", "/sdcard/Music/Artista/Tema.opus"),
            ),
            fallidas = listOf("https://youtu.be/x"),
            papelera = listOf("/sdcard/Music/Artista/.Otro.opus.borrando"),
        )
        assertEquals(h, HistorialDescargas.cargar(HistorialDescargas.guardar(h)))

        // Lo roto o lo que no escondió la app se ignora (nunca borrar un archivo cualquiera)
        val raro = HistorialDescargas.cargar(
            """{"descargados": [{"nombre": "sin ruta"}, 3], "fallidas": ["  ", "u"], "papelera": ["/sdcard/DCIM/foto.jpg"]}""")
        assertTrue(raro.entradas.isEmpty())
        assertEquals(listOf("u"), raro.fallidas)
        assertTrue(raro.papelera.isEmpty())
        assertTrue(HistorialDescargas.cargar("no es json").entradas.isEmpty())

        // Como mucho MAX_ENTRADAS
        val muchos = HistorialDescargas.Historial(entradas = List(HistorialDescargas.MAX_ENTRADAS + 10) {
            HistorialDescargas.Entrada("$it", "/a/$it")
        })
        assertEquals(HistorialDescargas.MAX_ENTRADAS, HistorialDescargas.cargar(HistorialDescargas.guardar(muchos)).entradas.size)

        assertEquals("/sdcard/Movies/Canal/.Video 1.mkv.borrando", HistorialDescargas.rutaEscondida("/sdcard/Movies/Canal/Video 1.mkv"))
    }

    // ── Ajustes de la versión Qt (QSettings) ──
    @Test fun ajustesQt() {
        val ini = """
            [General]
            ytdlp\version=2026.11.20

            [descargas]
            servidor=true

            [respaldo]
            persona=juan
            celular="Galaxy S22"
            ultimo=@DateTime(\0\0\0\x10\0\0\0\0\0\0%\x8e\xbb\x2*f\xc2\0)
        """.trimIndent()
        val a = AjustesIni.leer(ini)
        assertEquals("juan", a["respaldo/persona"])
        assertEquals("Galaxy S22", a["respaldo/celular"])
        assertEquals("true", a["descargas/servidor"])
        assertEquals("2026.11.20", a["ytdlp/version"])
        // Un QDateTime local: 26/11/2026 10:05:33.250 en la zona del celular
        val zona = ZoneId.of("America/Argentina/Buenos_Aires")
        val esperado = LocalDateTime.of(2026, 11, 26, 10, 5, 33, 250_000_000).atZone(zona).toInstant().toEpochMilli()
        assertEquals(esperado, AjustesIni.fecha(a["respaldo/ultimo"]!!, zona))
        assertNull(AjustesIni.fecha("no es fecha", zona))
    }

    // ── Pistas (calidad, audio y subtítulos) ──
    @Test fun pistas() {
        val oferta = OfertaVideo()
        assertTrue(oferta.vacia)
        val args = argumentosEleccion(Eleccion(listOf("es", "en"), listOf("es"), 720, "avc1", ""), "/tmp/subs")
        val texto = args.joinToString(" ")
        assertTrue(texto, "720" in texto)
        assertTrue(texto, "es" in texto)
        assertEquals(listOf("--merge-output-format", "mkv", "--remux-video", "mkv"), args.take(4))
        assertFalse("-f" in argumentosEleccion(Eleccion(), "/tmp/subs"))     // sin nada elegido, lo de siempre
    }

    // ── Formato del archivo (los mismos resultados que tst_descargas de comun-qt) ──
    @Test fun contenedores() {
        val mp4 = argumentosEleccion(Eleccion(contenedor = "mp4"), "/tmp/subs")
        assertEquals("mp4", mp4[1]); assertEquals("mp4", mp4[3])
        assertEquals("vcodec:h264,acodec:aac", mp4[mp4.indexOf("-S") + 1])
        assertTrue(mp4[mp4.indexOf("-f") + 1].startsWith("bv[vcodec~=?'^(avc"))

        val webm = argumentosEleccion(Eleccion(subtitulos = listOf("es"), vcodec = "h264", contenedor = "webm"), "/tmp/subs")
        assertEquals("webm", webm[1])
        assertTrue("--no-embed-thumbnail" in webm)
        assertEquals("vtt", webm[webm.indexOf("--convert-subs") + 1])
        assertEquals("bv[vcodec~='^(vp0?[89]|av01)']+ba[acodec~='^(opus|vorbis)']/" +
            "bv*[vcodec~='^(vp0?[89]|av01)']+ba[acodec~='^(opus|vorbis)']/" +
            "b[vcodec~='^(vp0?[89]|av01)'][acodec~='^(opus|vorbis)']", webm[webm.indexOf("-f") + 1])

        val sinFormato = "[youtube] x: Requested format is not available"
        assertTrue("MKV o MP4" in explicarFallo(sinFormato, "webm"))
        assertEquals(sinFormato, explicarFallo(sinFormato, ""))

        assertEquals("mkv", OpcionesPistas.contenedor("avi"))
        assertFalse(OpcionesPistas.entraEn("vp8", "mp4"))
        assertFalse(OpcionesPistas.entraEn("aac", "webm"))
        assertTrue(OpcionesPistas.entraEn("", "webm"))
        assertEquals("AAC — no entra en WebM", OpcionesPistas.textoCodecAudio("aac", "webm"))
        assertEquals(listOf("mkv", "mp4", "webm"), OpcionesPistas.TARJETAS.map { it.id })
        assertTrue(OpcionesPistas.TARJETAS[0].recomendado && OpcionesPistas.TARJETAS.drop(1).none { it.recomendado })
        assertTrue(OpcionesPistas.explicacion(0, "", emptyList(), "mp4").startsWith("El archivo queda en MP4"))
    }

    // ── Clave del celular para los respaldos (la puerta del servidor, respaldo-equipos.py) ──
    @Test fun claveRespaldoRespuestas() {
        val r = ClaveRespaldo.leer("ESTADO activo\nEQUIPO android-galaxy-1a2b\nCARPETA celular juan/Galaxy S22 [Juan]\nCARPETA linux juan/Linux\n")
        assertEquals("activo", r.estado)
        assertEquals("android-galaxy-1a2b", r.equipo)
        assertEquals("juan/Galaxy S22 [Juan]", r.carpetas["celular"])
        assertEquals(ClaveRespaldo.Acceso.Clave, ClaveRespaldo.decidir(r, "juan/Galaxy S22 [Juan]"))
        assertEquals(ClaveRespaldo.Acceso.CarpetaDistinta, ClaveRespaldo.decidir(r, "juan/Moto"))
        assertTrue("Avisale a Sebastián" in ClaveRespaldo.textoCarpetaDistinta(r, "juan/Moto"))
        val p = ClaveRespaldo.leer(listOf("ESTADO pendiente", "EQUIPO android-x-0001", "CARPETA celular juan/Moto", "MOTIVO la carpeta ya existe"))
        assertEquals(ClaveRespaldo.Acceso.Pendiente, ClaveRespaldo.decidir(p, "juan/Moto"))
        assertTrue("la carpeta ya existe" in ClaveRespaldo.textoPendiente(p))
        assertEquals(ClaveRespaldo.Acceso.CarpetaDistinta, ClaveRespaldo.decidir(p, "juan/Otro"))
        // Activa sin carpeta de celular, error o respuesta rara: hay que pedir el alta
        assertEquals(ClaveRespaldo.Acceso.FaltaAlta, ClaveRespaldo.decidir(ClaveRespaldo.leer("ESTADO activo\nCARPETA linux juan/Linux"), "juan/Moto"))
        assertEquals(ClaveRespaldo.Acceso.FaltaAlta, ClaveRespaldo.decidir(ClaveRespaldo.leer("<html>404</html>"), "juan/Moto"))
        assertEquals("muchos pedidos", ClaveRespaldo.leer("ERROR muchos pedidos").motivo)
    }

    @Test fun claveRespaldoPedido() {
        assertEquals(listOf("android:9774d56d682e549c"), ClaveRespaldo.huellas("9774D56D682E549C"))
        assertEquals(emptyList<String>(), ClaveRespaldo.huellas("0000000000000000"))
        assertEquals(emptyList<String>(), ClaveRespaldo.huellas("no-es-hex"))
        assertEquals(emptyList<String>(), ClaveRespaldo.huellas(null))
        val json = JSONObject(ClaveRespaldo.pedidoAlta("ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIExample respaldo@android\n",
            "Galaxy \"S22\"\\", listOf("android:9774d56d682e549c"), "juan/Galaxy S22"))
        assertEquals("ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIExample", json.getString("clave"))
        assertEquals("android", json.getString("plataforma"))
        assertEquals("Galaxy \"S22\"\\", json.getString("nombre"))
        assertEquals("android:9774d56d682e549c", json.getJSONArray("huellas").getString(0))
        assertEquals("juan/Galaxy S22", json.getJSONObject("carpetas").getString("celular"))
        assertEquals("\"a\\u0001b\"", ClaveRespaldo.json("a\u0001b"))
    }

    @Test fun claveRespaldoArgumentos() {
        assertEquals("foto [[]1[]] [*][?].jpg", ClaveRespaldo.escaparComodines("foto [1] *?.jpg"))
        assertEquals("--backup-dir=Galaxy S22.anteriores/2026-12-13_10-00", ClaveRespaldo.argumentoBackupDir("Galaxy S22", "2026-12-13_10-00"))
        assertEquals("--rsync-path=respaldo celular", ClaveRespaldo.rsyncPath(false))
        assertEquals("--rsync-path=raid celular", ClaveRespaldo.rsyncPath(true))
        assertEquals(listOf("sebastian@1.2.3.4:Moto [[]1[]]", ":Moto [[]1[]].anteriores"),
            ClaveRespaldo.origenesListado("sebastian@1.2.3.4", "Moto [1]"))
        assertEquals("Moto/", ClaveRespaldo.origenRestauracion("Moto", "", ""))
        assertEquals("Moto/DCIM/", ClaveRespaldo.origenRestauracion("Moto", "", "DCIM"))
        assertEquals("Moto.anteriores/2026-12-01_10-00/Fotos [[]1[]]/",
            ClaveRespaldo.origenRestauracion("Moto", "2026-12-01_10-00", "Fotos [1]"))
    }
}
