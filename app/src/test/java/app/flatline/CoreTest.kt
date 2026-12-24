package app.flatline

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class CoreTest {
    private fun header(mode: Mode = Mode.DRAIN, cfg: Config = Config()) =
        JSONObject().put("t", "start").put("id", "r1").put("mode", mode.name).put("boot", 7).put("config", cfg.toJson())
    private fun sample(el: Long, lvl: Int, plug: Boolean = false, cool: Boolean = false, vis: Boolean = true) = JSONObject().put("t", "s").put("el", el)
        .put("lvl", lvl).put("mv", 4000).put("ma", 2000.0).put("tc", 40.0).put("vis", vis).put("plug", plug).put("cool", cool)
    private fun event(k: String, d: String = "") = JSONObject().put("t", "e").put("el", 1).put("k", k).put("d", d)

    /** 100% to [endLevel] over 3 h, sampled every 5 s, with every metric at factor x its reference. */
    private fun drain(endLevel: Int = 0, factor: Double = 1.0, worst: Double = .7, cfg: Config = Config()): List<JSONObject> {
        val n = 3 * 720
        val out = mutableListOf(header(cfg = cfg))
        for (i in 0..n) out += sample(i * 5000L, 100 - (100 - endLevel) * i / n)
        for (loop in 1..50) for (m in Metric.entries) {
            val f = factor * if (loop > 25) worst else 1.0
            out += JSONObject().put("t", "m").put("el", loop * 200_000L).put("loop", loop).put("k", m.key).put("v", if (m.lowerIsBetter) m.reference / f else m.reference * f)
        }
        return out
    }
    private fun run(l: List<JSONObject>) = RunData.parse(l)!!
    private fun score(l: List<JSONObject>, boot: Int = 8) = Scoring.summarize(run(l), boot, Baseline.PROVISIONAL)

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
        assertEquals(1000, s.performance); assertEquals(1000, s.endurance); assertEquals(1.0, s.stability!!, 1e-9)
        assertEquals(180.0, s.runtimeMin, .01); assertEquals(24.0, s.energyWh, .01); assertTrue(s.caveats.isEmpty())
        assertEquals(1074, s.score) // perfectly stable beats the 70% reference
    }
    @Test fun ownBaselineGivesExactly1000() {
        val r = run(drain(0, .8)); val s = Scoring.summarize(r, 8, Baseline.PROVISIONAL)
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
    @Test fun configRoundTrips() { val c = Config(5, 720, 80, 4, setOf(Phase.AI)); assertEquals(c, Config.fromJson(c.toJson())) }
    @Test fun weightsSumToOne() = assertEquals(1.0, Metric.entries.sumOf { it.weight }, 1e-9)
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
