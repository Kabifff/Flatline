package app.flatline

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class CoreTest {
    private fun header(mode: Mode = Mode.DRAIN, cfg: Config = Config()) =
        JSONObject().put("t", "start").put("id", "r1").put("mode", mode.name).put("boot", 7).put("scoreVersion", SCORE_VERSION).put("config", cfg.toJson())
    private fun sample(el: Long, lvl: Int, plug: Boolean = false, cool: Boolean = false, vis: Boolean = true) = JSONObject().put("t", "s").put("el", el)
        .put("lvl", lvl).put("mv", 4000).put("ma", 2000.0).put("tc", 40.0).put("vis", vis).put("plug", plug).put("cool", cool)
    private fun event(k: String, d: String = "") = JSONObject().put("t", "e").put("el", 1).put("k", k).put("d", d)

    /** 100% to [endLevel] over 3 h, sampled every 5 s, with every metric at factor x its reference. */
    private fun drain(endLevel: Int = 0, factor: Double = 1.0, worst: Double = .7, cfg: Config = Config()): List<JSONObject> {
        val n = 3 * 720
        val out = mutableListOf(header(cfg = cfg))
        for (i in 0..n) out += sample(i * 5000L, 100 - (100 - endLevel) * i / n)
        for (loop in 1..50) for (m in cfg.expected) {
            val f = factor * if (loop > 25) worst else 1.0
            out += JSONObject().put("t", "m").put("el", loop * 200_000L).put("loop", loop).put("k", m.key).put("v", if (m.lowerIsBetter) m.reference / f else m.reference * f)
        }
        return out
    }
    private fun run(l: List<JSONObject>) = RunData.parse(l)!!
    private fun score(l: List<JSONObject>, boot: Int = 8) = Scoring.summarize(run(l), boot, Baseline.provisional(Profile.TORTURE))

    @Test fun publicFieldsRequireConsent() {
        val rows=drain()
        val r=run(rows)
        val s=score(rows)
        val fields=PublicDetails("012345abcdef","Europe",true)
        val ordinary=Leaderboard.payload(r,s,false,fields)
        val basic=Leaderboard.payload(r,s,true)
        for(key in listOf("pilot","region","meanW","maker")) {
            assertFalse(ordinary.has(key))
            assertFalse(basic.has(key))
        }
        val shared=Leaderboard.payload(r,s,true,fields)
        assertEquals("Europe",shared.getString("region"))
        assertEquals("012345abcdef",shared.getString("pilot"))
        assertTrue(shared.getDouble("meanW")>0)
    }

    @Test fun tornFinalLineIsDropped() {
        val f = File.createTempFile("run", ".log")
        Journal(f).use { j -> j.write(header()); j.write(sample(1, 3)); j.write(sample(2, 1)) }
        val full = f.readBytes()
        for (cut in 1..40) { f.writeBytes(full.copyOf(full.size - 1 - cut)); assertEquals(2, Journal.read(f).size) }
        Journal(f).use { it.write(sample(3, 0)) } // appending after a torn line must not lose the new record
        assertEquals(listOf(3, 0), run(Journal.read(f)).samples.map { it.level })
        f.appendBytes(ByteArray(4096)) // zero-filled block, as filesystems can leave after power loss
        assertEquals(3, Journal.read(f).size)
    }
    @Test fun outcomes() {
        assertEquals(Outcome.DRAINED, score(drain(0)).outcome)
        assertEquals(Outcome.DRAINED, score(drain(1) + event("shutdown")).outcome)
        assertEquals(Outcome.INTERRUPTED, score(drain(1), boot = 7).outcome)
        assertEquals(Outcome.RESTARTED, score(drain(60) + event("shutdown")).outcome)
        assertEquals(Outcome.POWER_LOST, score(drain(20)).outcome)
        assertEquals(Outcome.STOPPED, score(drain(0) + event("end", "stopped")).outcome)
    }
    @Test fun referencePhoneScoresAbout1000() {
        val s = score(drain(worst = 1.0))
        assertEquals(1000, s.performance); assertEquals(900, s.endurance); assertEquals(1.0, s.stability!!, 1e-9)
        assertEquals(180.0, s.runtimeMin, .01); assertEquals(24.0, s.energyWh, .01); assertTrue(s.caveats.isEmpty())
        assertEquals((1000 * Math.pow(.9, .35) * Math.pow(1 / .7, .2)).toInt(), s.score!!, 1)
    }
    @Test fun ownBaselineGivesExactly1000() {
        val r = run(drain(0, .8)); val s = Scoring.summarize(r, 8, Baseline.provisional(Profile.TORTURE))
        assertEquals(1000, Scoring.summarize(r, 8, Scoring.baselineFrom(r, s, "x")!!).score)
    }
    @Test fun fasterScoresHigherAndThrottlingLower() {
        assertTrue(score(drain(factor = 1.2)).score!! > score(drain()).score!!)
        assertTrue(score(drain(worst = .5)).score!! < score(drain()).score!!)
    }
    @Test fun incompleteDrainHasNoOverallScore() {
        val s = score(drain(40)); assertNull(s.score); assertNotNull(s.performance); assertTrue("Did not reach empty" in s.caveats)
        assertNull(Scoring.baselineFrom(run(drain(40)), s, "x"))
    }
    @Test fun chargingCoolingAndGapsDoNotExtendRuntime() {
        val l = listOf(header(), sample(0, 100), sample(5000, 100), sample(10000, 100, plug = true), sample(15000, 100), sample(20000, 100, cool = true),
            sample(25000, 99), sample(1_000_000, 98), sample(1_005_000, 98))
        val s = score(l); assertEquals(20 / 60.0 - 5 / 60.0, s.runtimeMin, 1e-6); assertEquals(5 / 60.0, s.coolingMin, 1e-6)
        assertTrue("Charger was connected" in s.caveats); assertTrue(s.caveats.any { "missing" in it })
    }
    @Test fun customSettingsAreUnranked() = assertTrue("Custom settings" in score(drain(cfg = Config(phaseSec = 5))).caveats)
    @Test fun emptyRunDoesNotCrash() { assertNull(score(listOf(header())).score); assertNull(RunData.parse(emptyList())) }
    @Test fun configRoundTrips() { val c = Config(5, 720, 80, 4, Profile.TORTURE, setOf(Phase.AI)); assertEquals(c, Config.fromJson(c.toJson())) }
    @Test fun weightsSumToOne() = assertEquals(1.0, Config().expected.sumOf { it.weight }, 1e-9)
    private fun assertEquals(a: Int, b: Int, within: Int) = assertTrue("$a vs $b", Math.abs(a - b) <= within)
    @Test fun optionalTestsAreNotScoredOrMissed() {
        val l = drain(); val rays = l + JSONObject().put("t", "m").put("el", 1).put("loop", 1).put("k", "vk_rays").put("v", 5.0)
        assertEquals(score(l).score, score(rays).score); assertTrue(score(l).caveats.isEmpty())
    }
    @Test fun missingTestIsNamed() = assertEquals(listOf("Did not run: web pages"), score(drain().filter { it.optString("k") != "web" }).caveats)
    @Test fun everydayProfilesAreScoredOnTheirOwn() {
        val r = run(drain(cfg = Config.standard(Profile.GAMING), worst = .95)); val s = Scoring.summarize(r, 8, Baseline.provisional(Profile.GAMING))
        assertTrue(s.caveats.isEmpty()); assertEquals(setOf(Metric.GAME_FPS), s.means.keys); assertEquals(545, s.endurance)
        for (p in Profile.entries) { val c = Config.standard(p); assertTrue(c.isStandard); assertEquals(c, Config.fromJson(c.toJson())) }
    }
    @Test fun wrongCalculationsBlockRanking() {
        val s = score(drain() + JSONObject().put("t", "c").put("el", 9).put("loop", 3).put("n", 1000).put("bad", 2).put("core", 6))
        assertEquals(2L, s.errors); assertTrue("2 wrong calculations" in s.caveats)
    }
    @Test fun throttlingReport() {
        val b = Baseline.provisional(Profile.TORTURE)
        val r = Report.throttling(run(drain()), b)
        assertTrue(r.toString(), r[0].startsWith("Kept at least 90% of its starting speed for 1 h 2")); assertTrue(r[1].contains("70%")); assertTrue(r[2].contains("70%"))
        assertTrue(Report.throttling(run(drain(worst = .97)), b)[0].startsWith("No real slowdown"))
        assertEquals(1, Report.throttling(run(listOf(header())), b).size)
    }
    @Test fun batteryHealth() {
        // 2,000 mA for 3 h = 6,000 mAh by current
        assertEquals(6000.0, Report.battery(run(drain()), 6000)!!.fullMah, 5.0); assertEquals(100, Report.battery(run(drain()), 6000)!!.percent)
        val n = drain().map { if (it.optString("t") == "s") JSONObject(it.toString()).put("cc", 45.0 * it.getInt("lvl") + 20) else it }
        val h = Report.battery(run(n), 5000)!!; assertTrue(h.fromGauge); assertEquals(90, h.percent)
        assertNull(Report.battery(run(drain(60)), 5000)); assertNull(Report.battery(run(drain()), 1500))
    }
    @Test fun onlyIndependentCleanDrainsCalibrate() {
        fun result(id: String, factor: Double): RunData {
            val lines = drain(factor = factor)
            lines.first().put("id", id)
            return run(lines + event("scored", "DRAINED"))
        }
        val a = result("a", .8)
        val b = result("b", 1.0)
        val c = result("c", 1.3)
        assertNull(Diagnostics.pooled(listOf(a,a,b)))
        val median = Diagnostics.pooled(listOf(a,b,c))!!
        assertEquals(score(drain()).means.getValue(Metric.CPU_SINGLE),median.values.getValue(Metric.CPU_SINGLE),.01)
        c.header.put("restored",true)
        assertNull(Diagnostics.pooled(listOf(a,b,c)))
        assertFalse(Leaderboard.eligible(c,score(drain())))
    }
    @Test fun rechargeReport() {
        val l = listOf(header(Mode.RECHARGE)) + (0..60).map { sample(it * 60_000L, minOf(100, it * 2), plug = true) }
        val c = Report.recharge(run(l))!!; assertEquals(mapOf(20 to 10.0, 50 to 25.0, 80 to 40.0, 90 to 45.0, 100 to 50.0), c.minutesTo); assertEquals(8.0, c.peakW, 1e-9)
    }
    /** The server scores results itself. These files tie its copy of the formula to this one. Refresh with WRITE_FIXTURES=1. */
    @Test fun serverUsesTheSameFormula() {
        val dir = File("../server"); org.junit.Assume.assumeTrue(dir.isDirectory)
        val metrics = JSONObject().put("version", SCORE_VERSION).put("profiles", JSONObject().also { o -> Profile.entries.forEach { p -> val c = Config.standard(p)
            o.put(p.name, JSONObject().put("label", p.label).put("runtime", p.runtimeRef).put("stability", p.stabilityRef).put("phases", org.json.JSONArray(p.phases.map { it.name })).put("loopMin", p.phases.size * c.phaseSec / 60.0 * .5)) } })
            .put("metrics", JSONObject().also { o -> Metric.entries.forEach { m -> o.put(m.key, JSONObject().put("phase", m.phase.name).put("weight", m.weight).put("reference", m.reference).put("lower", m.lowerIsBetter).also { if (m.group == "Smoothness") it.put("max", m.reference) }) } })
        val cases = org.json.JSONArray(); for ((p, f, w) in listOf(Triple(Profile.TORTURE, .9, .7), Triple(Profile.GAMING, .95, .9))) {
            val r = run(drain(factor = f, worst = w, cfg = Config.standard(p)).onEach { if (it.optString("t") == "start") it.put("model", "SM-S948B").put("storageGb", 512).put("android", "16").put("build", "TEST").put("app", "0.2.0").put("wall", 1_760_000_000_000L) })
            val s = Scoring.summarize(r, 8, Baseline.provisional(p)); assertTrue(s.caveats.toString(), Leaderboard.eligible(r, s))
            cases.put(JSONObject().put("payload", Leaderboard.payload(r, s)).put("score", s.score).put("performance", s.performance).put("endurance", s.endurance).put("stability", s.stability))
        }
        for ((f, o) in listOf(File(dir, "src/metrics.json") to metrics, File(dir, "test/fixture.json") to JSONObject().put("cases", cases))) {
            if (System.getenv("WRITE_FIXTURES") != null) f.writeText(if (f.name == "metrics.json") o.toString(1) else o.toString())
            assertTrue("${f.name} is out of date", JSONObject(f.readText()).toString() == JSONObject(o.toString()).toString())
        }
    }
    @Test fun reminders() {
        val day = 86_400_000L; assertNull(Reminders.due(0, 0, 0, 0)); assertNull(Reminders.due(3, null, 0, 0))
        assertEquals(90 * day, Reminders.due(3, 0, 0, day)); assertNull(Reminders.due(3, 0, 91 * day, 100 * day)); assertTrue(Reminders.due(1, 0, 0, 60 * day)!! > 60 * day)
    }
    @Test fun findsPhones() {
        assertEquals("Galaxy S26 Ultra", Devices.find("SM-S948U1")!!.name); assertNull(Devices.find("Pixel 10"))
        assertTrue(Devices.isTarget("SM-S948B", 512)); assertFalse(Devices.isTarget("SM-S948B", 256))
    }
}

class ProbeTest {
    @Test fun currentUnits() {
        assertEquals(3500.0, Probe.milliamps(-3_500_000), 0.0) // microamps, as specified
        assertEquals(3500.0, Probe.milliamps(-3500), 0.0)      // milliamps, as many Samsung phones report
        assertEquals(0.0, Probe.milliamps(Long.MIN_VALUE), 0.0) // not supported
    }
}
