package app.flatline

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PrecisionTest {
    @Test fun oldConfigAndRoundTrip() {
        assertEquals(0,Config.fromJson(JSONObject()).startC)
        val experiment = Config(startC=33,shuffle=true,restSec=900,repeats=5)
        assertFalse(experiment.isStandard)
        assertEquals(experiment,Config.fromJson(experiment.toJson()))
    }

    @Test fun studentIntervalAndOutliers() {
        assertNull(trialStats(listOf(1.0,2.0)))
        val s = trialStats(listOf(99.0,100.0,101.0))!!
        assertEquals(2.484,s.radius,.001)
        assertEquals(1.0,s.cv,.0001)
        val noisy = trialStats(listOf(100.0,100.0,100.0,100.0,200.0))!!
        assertEquals(setOf(4),noisy.unusual)
        assertEquals(120.0,noisy.mean,0.0)
        assertEquals(0.0,trialStats(List(10){42.0})!!.radius,0.0)
    }

    @Test fun archiveRoundTrip() {
        val pass="a test fixture passphrase"
        val data=PrivateArchive.seal(pass){ it.write("original log".toByteArray()) }
        assertEquals("original log",PrivateArchive.open(pass,data.inputStream()).reader().readText())
    }

    @Test fun requireCompleteMatchingTrials() {
        val cfg=Config(startC=33,repeats=3,phases=setOf(Phase.CPU_SINGLE))
        val header=JSONObject().put("mode","STRESS").put("config",cfg.toJson())
        val events=(1..3).map { Event(0,"trial","$it|30.0|1|1000") } +
            (1..2).map { Event(0,"trial_complete",it.toString()) }
        val measures=listOf(Measure(1,1,Metric.CPU_SINGLE,1.0),Measure(2,2,Metric.CPU_MULTI,1.0),
            Measure(3,3,Metric.CPU_SINGLE,1.0))
        val run=RunData(header,emptyList(),measures,events)
        assertEquals(listOf(1),matchedTrials(run,Baseline.provisional(cfg.profile)).map { it.first })
    }

    @Test fun sweepCannotSetStability() {
        val cfg=Config(sweep=true,phases=setOf(Phase.GPU_SCENE))
        val header=JSONObject().put("mode","STRESS").put("config",cfg.toJson())
        val run=RunData(header,emptyList(),(1..5).map {Measure(0,it,Metric.GPU_SCENE,60.0)},emptyList())
        val s=Scoring.summarize(run,0,Baseline.provisional(cfg.profile))
        assertNull(s.score)
        assertNull(s.stability)
        assertTrue(s.groups.isEmpty())
    }
}
