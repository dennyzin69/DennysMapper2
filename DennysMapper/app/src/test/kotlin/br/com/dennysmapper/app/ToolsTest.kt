package br.com.dennysmapper.app

import br.com.dennysmapper.drone.*
import br.com.dennysmapper.geo.*
import br.com.dennysmapper.gis.*
import org.junit.Assert.*
import org.junit.Test

class ToolsTest {
    private val spots = listOf(-15.8 to -47.9, -15.8 to -47.898, -15.802 to -47.898, -15.802 to -47.9).mapIndexed { i, (a, o) -> Spot("Ponto ${i + 1}", GeoPoint(a, o), 30.0 + i, 18, 1000L + i) }

    @Test fun pontosVaoEVoltamDoArquivo() {
        assertEquals(spots, Codec.decodeSpots(Codec.encodeSpots(spots)))
        assertTrue(Codec.decodeSpots(Codec.encodeSpots(emptyList())).isEmpty())
    }

    @Test fun pontosExportamEmTodosOsFormatos() {
        for (f in listOf(GisFormat.KML, GisFormat.KMZ, GisFormat.SHP_ZIP, GisFormat.GEOJSON, GisFormat.GPX)) {
            val back = Gis.read(f, Gis.write(f, Codec.spotFeatures(spots), "Pontos").bytes.inputStream()).features.map { (it.geometry as Geometry.Point).p }
            assertEquals("$f", 4, back.size)
            back.zip(spots).forEach { (a, b) -> assertEquals(b.point.lat, a.lat, 1e-6); assertEquals(b.point.lon, a.lon, 1e-6) }
        }
    }

    @Test fun pontosViramPoligono() {
        val p = spotsPolygon(spots)
        assertEquals(4, p.outer.size); assertTrue(Measure.hectares(p) in 4.6..4.9)
        val back = Gis.read(GisFormat.SHP_ZIP, Gis.write(GisFormat.SHP_ZIP, listOf(Feature(Geometry.Polygon(p), "P")), "P").bytes.inputStream()).features.single().geometry as Geometry.Polygon
        assertEquals(Measure.hectares(p), Measure.hectares(back.polygon), 1e-3)
        for (bad in listOf(spots.take(2), listOf(spots[0], spots[2], spots[1], spots[3]))) try { spotsPolygon(bad); fail("aceitou contorno inválido") } catch (e: IllegalArgumentException) { }
    }

    @Test fun importaMesmoComNomeEstranho() {
        val f = listOf(Feature(Geometry.Polygon(spotsPolygon(spots)), "Talhão"))
        for (k in listOf(GisFormat.KML, GisFormat.KMZ, GisFormat.SHP_ZIP, GisFormat.GEOJSON, GisFormat.GPX)) {
            val b = Gis.write(k, f, "x").bytes
            for (name in listOf("DOC-20261231-WA0003", "arquivo.bin", "talhao.${k.extension}", "talhao.kml.txt")) assertEquals("$k $name", k, Gis.detect(name, b))
            assertEquals(1, Gis.read(k, b.inputStream()).features.size)
        }
        try { Gis.detect("foto.jpg", byteArrayOf(1, 2, 3, 4, 5)); fail("aceitou foto") } catch (e: GisFormatException) { }
    }

    @Test fun botoesDoControle() {
        val g = ButtonGestures(); var t = 0L; val got = ArrayList<Pair<RcButton, Gesture>>()
        fun step(presses: Int, down: Boolean, ms: Int) = repeat(ms / 100) { t += 100; got += g.update(DroneState(buttonPresses = mapOf(RcButton.C1 to presses), buttonsDown = if (down) setOf(RcButton.C1) else emptySet()), t) }
        step(5, false, 300); assertTrue(got.isEmpty())            // valor inicial não conta como toque
        step(6, false, 1000); assertEquals(listOf(RcButton.C1 to Gesture.TAP), got); got.clear()  // toque rápido demais para ver o botão abaixado
        step(7, true, 100); step(7, false, 100); step(8, true, 100); step(8, false, 1000); assertEquals(listOf(RcButton.C1 to Gesture.DOUBLE), got); got.clear()
        step(9, true, 2000); step(9, false, 1000); assertEquals(listOf(RcButton.C1 to Gesture.HOLD), got); got.clear()
        step(0, false, 1000); assertTrue(got.isEmpty())           // controle reconectado
        assertTrue(RcAction.entries.filter { it.inMission }.none { it in listOf(RcAction.PHOTO, RcAction.RECORD, RcAction.GIMBAL, RcAction.COLLECT) })
    }

    @Test fun vozDosMotores() {
        val v = Announcer(); v.update(DroneState(aircraftConnected = true, motorsOn = false), AutoStatus(), 100)
        assertEquals(listOf("Motores ligados"), v.update(DroneState(aircraftConnected = true, motorsOn = true), AutoStatus(), 200).phrases.map { it.text })
        assertEquals(listOf("Motores desligados"), v.update(DroneState(aircraftConnected = true, motorsOn = false), AutoStatus(), 300).phrases.map { it.text })
    }

    @Test fun vento() {
        val air = DroneState(aircraftConnected = true, flying = true, horizontalSpeed = 0.1, verticalSpeed = 0.0, headingDeg = 90.0, pitchDeg = 0.0, rollDeg = 0.0, aircraftModel = "DJI Mini 3")
        fun measure(d: DroneState): Wind? { val m = WindMeter(); var w: Wind? = null; repeat(60) { w = m.update(d, 1000L + it * 100) }; return w }
        // De frente para o leste com o nariz baixo: segura vento que vem do leste.
        measure(air.copy(pitchDeg = -10.0))!!.let { assertEquals("L", it.fromLabel); assertTrue(it.estimated && !it.weak && it.speedMs in 6.0..9.0) }
        // Inclinado para a direita, que é o sul.
        assertEquals("S", measure(air.copy(rollDeg = 10.0))!!.fromLabel); assertEquals("N", measure(air.copy(rollDeg = -10.0))!!.fromLabel); assertEquals("O", measure(air.copy(pitchDeg = 10.0))!!.fromLabel)
        assertTrue(measure(air.copy(pitchDeg = -0.5))!!.weak)
        assertNull(measure(air.copy(pitchDeg = -10.0, horizontalSpeed = 5.0))); assertNull(measure(air.copy(flying = false)))
        assertEquals(Wind(5.0, 45, false), measure(air.copy(windSpeed = 5.0, windFrom = "NORTH_EAST", pitchDeg = 10.0)))
        // Andando, guarda a última medida e diz a idade.
        val m = WindMeter(); repeat(60) { m.update(air.copy(pitchDeg = -10.0), 1000L + it * 100) }
        m.update(air.copy(pitchDeg = -25.0, horizontalSpeed = 8.0), 36_900).let { assertEquals("L", it!!.fromLabel); assertEquals(30, it.ageS) }
    }

    @Test fun cadastroDeClientes() {
        val c = Client("João\tda Silva", "(98) 99999-0000", "São Luís", "liga \\ antes\nsó de manhã", listOf("Boa Vista", "Santa Fé"), listOf("Pasta 1"))
        assertEquals(listOf(c, Client("Ana")), ClientCodec.decode(ClientCodec.encode(listOf(c, Client("Ana")))))
        assertEquals(emptyList<Client>(), ClientCodec.decode(ByteArray(0)))
        val p = br.com.dennysmapper.geo.GeoPolygon(listOf(GeoPoint(-3.0, -38.0), GeoPoint(-3.0, -37.9), GeoPoint(-2.9, -37.9)))
        val areas = listOf(Area("A", p, "Bruno", "Sítio"), Area("B", p, "Ana", "Roça"), Area("C", p))
        assertEquals(listOf("Ana", "Bruno"), allClients(listOf(Client("Ana", "1")), areas).map { it.name })
        assertEquals("1", allClients(listOf(Client("Ana", "1")), areas)[0].phone)
        assertEquals(listOf("Boa Vista", "Santa Fé"), c.allFarms(areas)); assertEquals(listOf("Roça"), Client("Ana").allFarms(areas))
        assertEquals(100, radarRange(87.0)); assertEquals(25, radarRange(0.0)); assertEquals("02:05", clock(125)); assertEquals("1:00:01", clock(3601))
    }

    @Test fun pastasDePontos() {
        val p = Spot("Ponto 2", GeoPoint(-3.0, -38.0), 20.0, 15, 5L, folder = "Fazenda Boa Vista")
        assertEquals(p, Codec.decodeSpots(Codec.encodeSpots(listOf(p)))[0])
        // Arquivo de versão antiga, sem pasta.
        val old = String(Codec.encodeSpots(listOf(p))).replace(Regex(",\"pasta\":\"[^\"]*\""), "")
        assertTrue("pasta" !in old); assertEquals("", Codec.decodeSpots(old.toByteArray())[0].folder)
        assertEquals("Ponto 3", nextSpotName(listOf(p))); assertEquals("Ponto 1", nextSpotName(emptyList()))
    }

    @Test fun diarioGuardaELimita() {
        val f = java.io.File.createTempFile("diario", ".txt"); val j = Journal(f, 2_000)
        repeat(200) { j.addNow("ERRO", "falha número $it") }
        assertTrue(f.length() < 2_200); assertTrue(j.read().trim().endsWith("falha número 199"))
        j.clear(); assertEquals("", j.read())
    }

    @Test fun backupVaiEVolta() {
        val m = mapOf("areas.geojson" to "a".toByteArray(), "trajeto.txt" to "1,2".toByteArray())
        val r = Backup.unpack(Backup.pack(m, "1.0")); assertEquals(m.keys, r.keys); assertEquals("1,2", String(r["trajeto.txt"]!!))
        assertTrue(runCatching { Backup.unpack("lixo".toByteArray()) }.isFailure)
    }

    @Test fun pontoNaHora() {
        val now = Fix(10_000, -3.0, -38.0, 20.0)
        assertEquals(now, steadyFix(emptyList(), now))
        // Junto e recente entra na média; antigo ou de outro lugar, não.
        val r = steadyFix(listOf(Fix(9_500, -3.000002, -38.0, 20.0), Fix(5_000, -3.000002, -38.0, 20.0), Fix(9_900, -3.0005, -38.0, 20.0)), now)
        assertEquals(-3.000001, r.lat, 1e-9)
    }

    @Test fun linhaDoVooVaiEVolta() {
        val t = listOf(GeoPoint(-3.1234567, -38.5), GeoPoint(-3.2, -38.6))
        assertEquals(t, decodeTrack(encodeTrack(t))); assertEquals(t.take(1), decodeTrack("-3.1234567,-38.5\nlixo\n-3.2".toByteArray())); assertEquals(emptyList<GeoPoint>(), decodeTrack(encodeTrack(emptyList())))
    }

    @Test fun situacaoDoVoo() {
        val d = DroneState(aircraftConnected = true, controllerConnected = true)
        assertEquals("Conecte o controle", flightStatus(DroneState(), AutoStatus())); assertEquals("Em voo", flightStatus(d.copy(flying = true), AutoStatus()))
        assertEquals("Voltando para casa", flightStatus(d.copy(flying = true, goingHome = true), AutoStatus()))
        assertEquals("Voando a rota · 3/20", flightStatus(d.copy(flying = true), AutoStatus(AutoPhase.FLYING, "Voando a rota", photos = 3, total = 20)))
        assertEquals("N", modeLetter(d.copy(modeSwitch = "P"))); assertEquals("S", modeLetter(d.copy(modeSwitch = "S"))); assertEquals(null, modeLetter(d))
    }

    @Test fun nomesDaCamera() {
        assertEquals("4:3", cameraLabel(RATIO_4_3)); assertEquals("16:9", cameraLabel("RATIO_16COLON9")); assertEquals("1/800", cameraLabel("SHUTTER_SPEED1_800"))
        assertEquals("-0,7", cameraLabel("NEG_0P7EV")); assertEquals("+1,0", cameraLabel("POS_1P0EV")); assertEquals("0", cameraLabel("NEG_0EV")); assertEquals("400", cameraLabel("ISO_400")); assertEquals("Automático", cameraLabel("ISO_AUTO"))
    }

    private val on = DroneState(aircraftConnected = true, flying = true, batteryPercent = 60, satellites = 18, signalPercent = 100, windLevel = 0)

    @Test fun avisosDaMissao() {
        val v = Announcer(); var t = 0L
        fun step(d: DroneState, a: AutoStatus): List<String> { t += 100; return v.update(d, a, t).phrases.filter { it.sound != Sound.TELEMETRY }.map { it.text } }
        step(on.copy(flying = false), AutoStatus())
        assertEquals(listOf("Decolando"), step(on.copy(flying = false), AutoStatus(AutoPhase.TAKEOFF, total = 20)))
        assertEquals(emptyList<String>(), step(on, AutoStatus(AutoPhase.TAKEOFF, total = 20)))
        assertEquals(listOf("Missão iniciada"), step(on, AutoStatus(AutoPhase.FLYING, total = 20)))
        assertEquals(listOf("Metade da missão concluída"), step(on, AutoStatus(AutoPhase.FLYING, total = 20, photos = 10)))
        assertEquals(emptyList<String>(), step(on, AutoStatus(AutoPhase.FLYING, total = 20, photos = 11)))
        assertEquals(listOf("Missão concluída. 20 fotos", "Drone voltando para casa"), step(on, AutoStatus(AutoPhase.DONE, total = 20, photos = 20, returning = true)))
        // O drone confirma o retorno logo depois: não repete.
        assertEquals(emptyList<String>(), step(on.copy(goingHome = true), AutoStatus(AutoPhase.DONE, total = 20, photos = 20, returning = true)))
        assertEquals(listOf("Drone no chão"), step(on.copy(flying = false), AutoStatus(AutoPhase.DONE, total = 20, photos = 20)))
    }

    @Test fun alertasNaoRepetemToda_Hora() {
        val v = Announcer(); var t = 0L; val said = ArrayList<String>()
        fun step(d: DroneState) { t += 100; said += v.update(d, AutoStatus(), t).phrases.filter { it.sound != Sound.TELEMETRY }.map { it.text } }
        step(on)
        repeat(200) { step(on.copy(windLevel = it % 2)) }          // vento oscilando por 20 s
        assertEquals(listOf("Alerta de vento forte"), said); said.clear()
        for (b in 59 downTo 28) repeat(3) { step(on.copy(batteryPercent = b)) }
        assertEquals(listOf("Bateria do drone em 50 por cento", "Bateria do drone em 40 por cento", "Bateria do drone em 30 por cento"), said); said.clear()
        repeat(100) { step(on.copy(batteryPercent = 28, satellites = 7)) }
        assertEquals(listOf("Sinal de GPS fraco"), said)
        // Sem informação não há alerta.
        said.clear(); step(DroneState(aircraftConnected = true, flying = true)); assertEquals(emptyList<String>(), said)
        assertTrue(v.update(DroneState(aircraftConnected = true, flying = true, photoCount = 1), AutoStatus(), t + 100).photo)
    }
}
