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
}
