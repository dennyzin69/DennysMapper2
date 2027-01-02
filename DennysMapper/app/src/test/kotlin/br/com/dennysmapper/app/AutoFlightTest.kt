package br.com.dennysmapper.app

import br.com.dennysmapper.drone.*
import br.com.dennysmapper.geo.*
import br.com.dennysmapper.planner.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class AutoFlightTest {
    private val f = LocalFrame(GeoPoint(-15.8, -47.9))
    private val area = GeoPolygon(listOf(0 to 0, 180 to 0, 180 to 120, 0 to 120).map { f.toGeo(Vec2(it.first.toDouble(), it.second.toDouble())) })
    private val form = Form(height = "50", speed = "6", azimuth = "30")
    private val limits = SafetyLimits()

    /** Aeronave de mentira que obedece como a real: só com o comando concedido e só enquanto ele durar. */
    private inner class Fake : DroneLink {
        override val state = MutableStateFlow(DroneState(sdk = SdkPhase.REGISTERED, controllerConnected = true, aircraftConnected = true, cameraConnected = true, batteryPercent = 95, satellites = 16,
            headingDeg = 0.0, vNorth = 0.0, vEast = 0.0, verticalSpeed = 0.0, flying = false, homeSet = true, gimbalPitch = -90.0, appInControl = false))
        var p = Vec2(-25.0, -25.0); var h = 0.0; var vx = 0.0; var vy = 0.0; var vz = 0.0; var hd = 0.0
        var now = 1000L
        var command: StickCommand? = null
        var control = false; var taking = false; var going = false
        var drain = 0.0; var battery = 95.0
        var photos = 0; var refusePhotos = false; var refuseControl: String? = null; var refuseRelease = 0
        var sentWithoutControl = 0; var frozen = false; var hideControl = false; var reportsMode = true; var enables = 0; var needsEnables = 1; var goHomeCalls = 0
        init { val g = f.toGeo(p); state.value = state.value.copy(homeLat = g.lat, homeLon = g.lon); publish() }

        fun publish() { val g = f.toGeo(p); if (!frozen) state.value = state.value.copy(lat = g.lat, lon = g.lon); state.value = state.value.copy(heightM = h, headingDeg = hd, vNorth = vy, vEast = vx, verticalSpeed = vz, batteryPercent = battery.toInt(), appInControl = control && !hideControl, controlOwner = "UNKNOWN", appMode = if (reportsMode) control && enables >= needsEnables else null, updatedAtMs = now) }
        fun advance() {
            now += 100
            val s = state.value
            if (s.flying == true) battery -= drain
            var wx = 0.0; var wy = 0.0; var wz = 0.0
            val c = command
            if (control && c != null && enables >= needsEnables) { val a = hd * PI / 180; wx = c.forward * sin(a) + c.right * cos(a); wy = c.forward * cos(a) - c.right * sin(a); wz = c.up; hd = (hd + c.yawRateDeg * 0.1 + 360) % 360 }
            if (taking) { wz = 1.0; if (h > 1.2) { taking = false } }
            if (going) { val d = Vec2(-25.0, -25.0) - p; val m = hypot(d.x, d.y); if (m > 1) { wx = d.x / m * 8; wy = d.y / m * 8 } else { wz = -2.0; if (h <= 0.1) { going = false; state.value = state.value.copy(flying = false) } } }
            vx += (wx - vx) * 0.25; vy += (wy - vy) * 0.25; vz += (wz - vz) * 0.25
            p += Vec2(vx, vy) * 0.1; h = max(0.0, h + vz * 0.1)
            publish()
        }
        override fun reconnect() = Unit
        override fun takePhoto(done: CommandResult) = done(null)
        override fun startInterval(seconds: Double, done: CommandResult) = done(null)
        override fun stopInterval(done: CommandResult) = done(null)
        override fun setRecording(on: Boolean, done: CommandResult) = done(null)
        override fun setGimbalPitch(degrees: Double, done: CommandResult) = done(null)
        override fun startReturnHome(done: CommandResult) { goHomeCalls++; going = true; done(null) }
        override fun stopReturnHome(done: CommandResult) { going = false; done(null) }
        override fun takeOff(done: CommandResult) { taking = true; state.value = state.value.copy(flying = true); done(null) }
        var stopped = false
        override fun stopTakeOff(done: CommandResult) { stopped = true; taking = false; done(null) }
        override fun takeControl(done: CommandResult) { if (refuseControl != null) done(refuseControl) else { control = true; enables++; done(null) } }
        override fun releaseControl(done: CommandResult) { if (refuseRelease > 0) { refuseRelease--; done("ocupado") } else { control = false; command = null; done(null) } }
        override fun send(command: StickCommand) { if (!control) sentWithoutControl++; this.command = command }
        override fun preparePhotos(raw: Boolean, done: CommandResult) = done(null)
        override fun setVideoMode(on: Boolean, done: CommandResult) = done(null)
        override fun setCamera(setting: CameraSetting, value: String, done: CommandResult) = done(null)
        override fun calibrateCompass(start: Boolean, done: CommandResult) = done(null)
        override fun calibrateImu(done: CommandResult) = done(null)
        var refuseFrom = -1; var refuseTo = -1; private var calls = 0
        override fun shoot(done: CommandResult) { calls++; if (refusePhotos || calls in refuseFrom..refuseTo) done("cartão cheio") else { photos++; done(null) } }
        override fun startSimulator(lat: Double, lon: Double, done: CommandResult) = done(null)
        override fun stopSimulator(done: CommandResult) = done(null)
        override fun attachVideo(surface: Any, width: Int, height: Int) = Unit
        override fun detachVideo(surface: Any) = Unit
    }

    private fun job(p: SurveyPlan) = AutoJob(p.blocks, 50.0, 6.0, p.geometry.photoSpacingM, p.lineSpacingM, -90.0)
    private val plan = SurveyPlanner.plan(area, form.toParams())

    private fun run(a: AutoFlight, d: Fake, maxS: Int = 2000, until: () -> Boolean = { !a.status.phase.active }): Boolean {
        repeat(maxS * 10) { a.tick(d.now, limits); if (until()) return true; d.advance() }
        return false
    }
    private fun settle(a: AutoFlight, d: Fake, s: Int) = repeat(s * 10) { a.tick(d.now, limits); d.advance() }

    @Test fun missaoInteiraDaDecolagemAoPouso() {
        val d = Fake(); val a = AutoFlight(d)
        assertNull(a.start(job(plan), d.now, limits))
        assertTrue(run(a, d))
        assertEquals(a.status.message, AutoPhase.DONE, a.status.phase)
        assertEquals(plan.photoCount, d.photos); assertEquals(plan.photoCount, a.status.photos)
        assertTrue(a.progress().second.isEmpty())
        settle(a, d, 120)
        assertFalse(d.control); assertEquals(1, d.goHomeCalls); assertEquals(false, d.state.value.flying); assertEquals(0, d.sentWithoutControl)
    }

    /** Bateria acaba, volta, troca, continua. Repete até terminar, gravando e lendo o arquivo a cada parada. */
    private fun record(a: AutoFlight, planned: Int) = FlightRecord("v", Area("T", area), form, 1, 2, planned, a.status.photoFailures, true, a.shots())

    @Test fun conferenciaDasFotos() {
        val d = Fake(); val a = AutoFlight(d)
        assertNull(a.start(job(plan), d.now, limits)); run(a, d)
        assertEquals(AutoPhase.DONE, a.status.phase)
        val r = record(a, plan.photoCount)
        assertEquals(a.status.photos, r.shots.size)
        val c = r.check()
        assertEquals(0, c.gaps.size); assertTrue("${c.seen} ${c.expected}", kotlin.math.abs(c.seen - c.expected) < 0.03)
        // Perder o fim do voo aparece como falha, e o conserto cobre só isso.
        val cut = r.copy(shots = r.shots.take(r.shots.size * 2 / 3))
        val k = cut.check()
        assertTrue(k.gapsHa > 0.2)
        val fix = cut.repair().plan()
        assertTrue("${fix.photoCount} de ${plan.photoCount}", fix.photoCount in 1..plan.photoCount * 2 / 3)
        val (x, y) = fix.blocks.flatMap { it.photos } to cut.shots
        val all = cut.copy(shots = y + x.map { Shot(it, 50.0, fix.azimuthDeg, it, 0) })
        assertEquals(0, all.check().gaps.size)
    }

    @Test fun fotosRecusadasNoMeioDaLinha() {
        val d = Fake(); val a = AutoFlight(d)
        d.refuseFrom = 12; d.refuseTo = 15 // duas fotos, com a nova tentativa de cada
        assertNull(a.start(job(plan), d.now, limits)); run(a, d)
        assertEquals(AutoPhase.DONE, a.status.phase); assertEquals(2, a.status.photoFailures)
        val r = record(a, plan.photoCount)
        assertEquals(a.status.photos, r.shots.size)
        val fix = r.repair().plan()
        assertTrue("${fix.photoCount}", fix.photoCount in 2..8)
        val back = RecordCodec.decode(RecordCodec.encode(listOf(r)))[0]
        assertEquals(r.shots.size, back.shots.size); assertEquals(r.form, back.form); assertEquals(r.planned, back.planned); assertTrue(back.finished)
        assertEquals(r.shots[3].headingDeg, back.shots[3].headingDeg, 1e-9); assertEquals(r.check().gaps.size, back.check().gaps.size)
    }

    @Test fun trocaDeBateriaEContinua() {
        var session = Session(Area("A", area), form, plan.azimuthDeg, plan.lineSpacingM, emptyList(), plan.paths())
        var flights = 0; var photos = 0
        while (session.remaining.isNotEmpty() && flights < 12) {
            val d = Fake().apply { drain = 0.055 }; val a = AutoFlight(d)
            assertNull(a.start(job(session.plan()), d.now, limits))
            assertTrue(run(a, d))
            if (a.status.phase != AutoPhase.DONE) assertTrue(a.status.message, a.status.message!!.contains("voltando para casa"))
            assertEquals(1, d.goHomeCalls); assertFalse(d.control)
            val (done, rest) = a.progress()
            session = session.copy(done = session.done + done, remaining = rest)
            session = Codec.decodeSessions(Codec.encodeSessions(listOf(session))).single()
            flights++; photos += d.photos
        }
        assertTrue("voos: $flights", flights in 2..11)
        assertTrue(session.remaining.isEmpty())
        assertTrue("$photos de ${plan.photoCount}", photos >= plan.photoCount && photos <= plan.photoCount + 2 * flights)
    }

    @Test fun mudaADirecaoNoMeio() {
        val d = Fake(); val a = AutoFlight(d)
        a.start(job(plan), d.now, limits)
        assertTrue(run(a, d) { a.status.photos >= plan.photoCount / 2 })
        a.pause()
        settle(a, d, 3)
        assertFalse(d.control)
        val (done, rest) = a.progress()
        val s = Session(Area("A", area), form, plan.azimuthDeg, plan.lineSpacingM, done, rest)
        val n = s.changed(s.area, form.copy(azimuth = "120"))
        assertEquals(done, n.done); assertEquals(120.0, n.azimuthDeg, 1e-9)
        assertTrue(n.plan().distanceM < plan.distanceM * 0.85)
        // Só a velocidade: as linhas ficam exatamente iguais.
        assertEquals(rest, s.changed(s.area, form.copy(speed = "4")).remaining)
        assertNull(a.start(job(n.plan()), d.now, limits))
        assertTrue(run(a, d)); assertEquals(AutoPhase.DONE, a.status.phase)
    }

    private fun interrupted(cause: (Fake, AutoFlight) -> Unit): Pair<Fake, AutoFlight> {
        val d = Fake(); val a = AutoFlight(d)
        assertNull(a.start(job(plan), d.now, limits))
        assertTrue(run(a, d) { a.status.photos >= 4 })
        cause(d, a)
        assertTrue(run(a, d, 30)); assertEquals(AutoPhase.PAUSED, a.status.phase)
        settle(a, d, 8)
        assertEquals(0, d.sentWithoutControl)
        return d to a
    }

    @Test fun mancheDevolveOComando() { val (d, a) = interrupted { x, _ -> x.state.value = x.state.value.copy(stick = 0.4) }; assertFalse(d.control); assertEquals(0, d.goHomeCalls); assertTrue(hypot(d.vx, d.vy) < 0.1); assertTrue(a.progress().second.isNotEmpty()) }
    @Test fun botaoDePausa() { val (d, _) = interrupted { x, _ -> x.state.value = x.state.value.copy(pausePressed = true) }; assertFalse(d.control) }
    @Test fun controleRetomaOComando() { val (_, a) = interrupted { x, _ -> x.control = false; x.state.value = x.state.value.copy(appInControl = false, controlReason = "RC_SWITCH") }; assertTrue(a.status.message!!, a.status.message!!.contains("chave de modo")) }
    @Test fun semTelemetria() { interrupted { x, _ -> x.state.value = x.state.value.copy(updatedAtMs = 0) ; x.now += 5000 } }
    @Test fun posicaoCongelada() { val (_, a) = interrupted { x, _ -> x.frozen = true }; assertTrue(a.status.message!!, a.status.message!!.contains("posição")) }
    @Test fun desconexao() { interrupted { x, _ -> x.state.value = x.state.value.copy(aircraftConnected = false) } }
    @Test fun cameraRecusa() { val (_, a) = interrupted { x, _ -> x.refusePhotos = true }; assertTrue(a.status.message!!.contains("cartão cheio")) }
    @Test fun poucosSatelites() { interrupted { x, _ -> x.state.value = x.state.value.copy(satellites = 6) } }
    @Test fun devolucaoTeimosa() { val (d, _) = interrupted { x, a -> x.refuseRelease = 3; a.pause() }; assertFalse(d.control) }

    @Test fun decolaEPairaAUmMetroEMeio() {
        val d = Fake(); val a = AutoFlight(d)
        assertNull(a.lift(d.now, limits))
        assertTrue(run(a, d, 60))
        assertEquals(AutoPhase.IDLE, a.status.phase); assertTrue(a.status.message!!, a.status.message!!.startsWith("Pairando"))
        settle(a, d, 20)
        assertFalse(d.control); assertEquals(0, d.photos); assertEquals(0, d.goHomeCalls); assertEquals(0, d.sentWithoutControl)
        assertTrue("altura ${d.h}", d.h in 1.35..1.8); assertTrue(abs(d.vz) < 0.05)
        assertEquals("O drone já está no ar", a.lift(d.now, limits))
        // Depois de pairar, a missão começa normalmente.
        assertNull(a.start(job(plan), d.now, limits)); assertFalse(a.status.lift)
    }

    @Test fun decolagemInterrompida() {
        val d = Fake(); val a = AutoFlight(d); a.lift(d.now, limits); settle(a, d, 1); a.pause()
        assertTrue(d.stopped); assertFalse(a.status.phase.active)
        val e = Fake(); val b = AutoFlight(e); b.lift(e.now, limits); run(b, e, 30) { b.status.phase == AutoPhase.HANDOVER || !b.status.phase.active }
        if (b.status.phase.active) { e.state.value = e.state.value.copy(stick = 0.5); b.tick(e.now, limits); assertFalse(b.status.phase.active) }
        settle(b, e, 5); assertFalse(e.control)
        val g = Fake(); g.refuseControl = "ocupado"; val c = AutoFlight(g); c.lift(g.now, limits); assertTrue(run(c, g, 30)); assertEquals(0, g.goHomeCalls)
        val x = Fake(); x.state.value = x.state.value.copy(satellites = 5); assertTrue(AutoFlight(x).lift(x.now, limits) != null); assertFalse(x.taking)
    }

    private val spots = listOf(Triple(10, 20, 12.0), Triple(60, 25, 12.0), Triple(70, 80, 30.0), Triple(0, 60, 6.0)).map { (x, y, h) -> SpotTarget(f.toGeo(Vec2(x.toDouble(), y.toDouble())), h) }

    @Test fun seguePontosCadaUmNaSuaAltura() {
        for (action in SpotAction.entries) {
            val d = Fake(); val a = AutoFlight(d); val seen = HashMap<Int, Double>(); var low = 99.0
            assertNull(a.follow(SpotJob(spots, action), d.now, limits))
            repeat(12000) {
                a.tick(d.now, limits)
                if (!a.status.phase.active) return@repeat
                val n = a.status.next - 1
                if (n >= 0) { val away = d.p.distanceTo(f.toLocal(spots[n].point)); if (a.status.step.startsWith("No ponto")) { assertTrue(away < 2.5); seen[n] = d.h } else if (hypot(d.vx, d.vy) > 2) low = min(low, d.h) }
                d.advance()
            }
            assertEquals(a.status.message, AutoPhase.IDLE, a.status.phase); assertTrue(a.status.message!!, a.status.message!!.startsWith("Último ponto"))
            spots.forEachIndexed { i, s -> assertTrue("altura no ponto ${i + 1}: ${seen[i]}", abs(s.heightM - seen[i]!!) < 1) }
            assertTrue("andou baixo: $low", low > 10.5)
            assertEquals(if (action == SpotAction.PHOTO) 4 else 0, d.photos); assertEquals(1, d.goHomeCalls); assertNull(a.nextSpot())
        }
    }

    @Test fun pontosParamEContinuam() {
        val d = Fake(); val a = AutoFlight(d)
        a.follow(SpotJob(spots, SpotAction.PASS), d.now, limits)
        assertTrue(run(a, d, 300) { a.status.next == 3 && a.status.nextM in 1..40 })
        d.state.value = d.state.value.copy(stick = 0.5); a.tick(d.now, limits)
        assertFalse(a.status.phase.active); assertEquals(2, a.nextSpot()); d.state.value = d.state.value.copy(stick = 0.0); settle(a, d, 5); assertFalse(d.control); assertEquals(0, d.goHomeCalls)
        assertNull(a.follow(SpotJob(spots, SpotAction.PASS, 2), d.now, limits)); a.tick(d.now, limits); assertEquals(3, a.status.next)
        assertTrue(run(a, d, 400)); assertTrue(a.status.message!!.startsWith("Último ponto"))
        val x = Fake(); assertTrue(AutoFlight(x).follow(SpotJob(listOf(spots[0].copy(heightM = 1.0)), SpotAction.PASS), x.now, limits)!!.contains("baixo demais"))
        val y = Fake(); assertTrue(AutoFlight(y).follow(SpotJob(listOf(spots[0].copy(heightM = 200.0)), SpotAction.PASS), y.now, limits) != null); assertFalse(y.taking)
    }

    @Test fun distanciaAteOProximoPonto() {
        val d = Fake(); val a = AutoFlight(d); a.start(job(plan), d.now, limits)
        val route = plan.route(); val order = ArrayList<Int>()
        run(a, d) { val s = a.status; if (s.next > 0) { if (order.lastOrNull() != s.next) order += s.next; val here = GeoPoint(d.state.value.lat!!, d.state.value.lon!!); assertEquals(Measure.distanceM(here, route[s.next - 1]), s.nextM.toDouble(), 2.0) }; !s.phase.active }
        assertEquals((1..route.size).toList(), order); assertEquals(0, a.status.next)
    }

    @Test fun naoComecaSemCondicoes() {
        fun blocked(change: DroneState.() -> DroneState): String { val d = Fake(); d.state.value = d.state.value.change(); val a = AutoFlight(d); val e = a.start(job(plan), d.now, limits); assertEquals(AutoPhase.IDLE, a.status.phase); assertFalse(d.taking || d.control); return e!! }
        blocked { copy(batteryPercent = 40) }; blocked { copy(satellites = null) }; blocked { copy(homeSet = false) }; blocked { copy(aircraftConnected = false) }
        assertTrue(blocked { copy(aircraftModel = "DJI Mini 4 Pro") }.contains("Mini 4 Pro")); blocked { copy(cameraConnected = false) }; blocked { copy(stick = 1.0) }; blocked { copy(simulatorUsed = true) }; blocked { copy(vNorth = null) }
        val far = SurveyPlanner.plan(GeoPolygon(area.outer.map { GeoPoint(it.lat + 0.02, it.lon) }), form.toParams())
        val d = Fake(); assertTrue(AutoFlight(d).start(job(far), d.now, limits)!!.contains("limite"))
    }

    @Test fun refazAMissaoDepoisDeTerminar() {
        val d = Fake(); val a = AutoFlight(d)
        repeat(3) { n ->
            assertNull(a.start(job(plan), d.now, limits)); assertTrue(run(a, d)); assertEquals(AutoPhase.DONE, a.status.phase)
            settle(a, d, 120)
            assertFalse(a.status.returning); assertEquals(plan.photoCount * (n + 1), d.photos)
        }
    }

    /** Parar em qualquer momento e continuar sempre chega ao fim, sem ficar preso tirando fotos no mesmo lugar. */
    @Test fun pararEmQualquerMomentoEContinuar() {
        for (t in 100..2400 step 57) {
            val d = Fake(); val a = AutoFlight(d); var n = 0
            assertNull(a.start(job(plan), d.now, limits)); run(a, d) { n++ >= t }; a.pause()
            settle(a, d, 3)
            val rest = a.progress().second
            if (rest.isEmpty()) continue
            val left = Session(Area("A", area), form, plan.azimuthDeg, plan.lineSpacingM, emptyList(), rest).plan()
            assertNull(a.start(job(left), d.now, limits)); assertTrue(run(a, d)); assertEquals("parou no passo $t: ${a.status.message}", AutoPhase.DONE, a.status.phase)
            assertTrue("parou no passo $t: ${d.photos}", d.photos <= plan.photoCount + 3)
        }
    }

    /** O Mini 3 informa dono desconhecido, pode não informar o modo e às vezes só obedece ao segundo pedido. */
    @Test fun entregaDoComandoNoMini3() {
        for ((mode, needs) in listOf(true to 1, false to 1, true to 2)) {
            val d = Fake().apply { reportsMode = mode; needsEnables = needs }; val a = AutoFlight(d)
            assertNull(a.start(job(plan), d.now, limits)); assertTrue(run(a, d))
            assertEquals("${a.status.message}", AutoPhase.DONE, a.status.phase); assertEquals(if (mode) needs else 2, d.enables)
        }
        val d = Fake().apply { hideControl = true }; val a = AutoFlight(d)
        a.start(job(plan), d.now, limits); assertTrue(run(a, d, 60))
        assertTrue(a.status.message!!, a.status.message!!.contains("dono=UNKNOWN")); settle(a, d, 8); assertFalse(d.control)
    }

    @Test fun saiuDoModoAutomatico() { val (_, a) = interrupted { x, _ -> x.needsEnables = 99 }; assertTrue(a.status.message!!, a.status.message!!.contains("modo automático")) }

    @Test fun modelosDeDrone() {
        assertEquals(DroneModel.MINI_3, DroneModel.of("DJI Mini 3")); assertEquals(DroneModel.MINI_4_PRO, DroneModel.of("DJI Mini 4 Pro"))
        assertEquals(DroneModel.MINI_3_PRO, DroneModel.of("DJI Mini 3 Pro")); assertEquals(null, DroneModel.of("DJI Mavic 3 Enterprise Series")); assertEquals(null, DroneModel.of(null))
        val m = Mission("1", "x", 5L, Area("A", area), form.copy(drone = DroneModel.MINI_4_PRO))
        assertEquals(m, Codec.decodeMissions(Codec.encodeMissions(listOf(m))).single())
    }

    @Test fun droneRecusaOComando() {
        val d = Fake().apply { refuseControl = "RC não está em N" }; val a = AutoFlight(d)
        a.start(job(plan), d.now, limits); assertTrue(run(a, d))
        assertTrue(a.status.message!!.contains("RC não está em N")); assertFalse(d.control)
    }
}
