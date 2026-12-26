package app.flatline

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NeonTest {
    @Test fun clampCustomControlsAndReadOldRuns() {
        assertEquals(Config(),Config.fromJson(JSONObject()))
        val cfg=Config.fromJson(JSONObject("""{"pauseAt":58,"repeats":999,"stopAt":150,"width":99999}"""))
        assertEquals(50,cfg.pauseAt)
        assertEquals(100,cfg.repeats)
        assertEquals(99,cfg.stopAt)
        assertEquals(2560,cfg.renderWidth)
        val custom=Config(stopAt=50,pauseAt=42,repeats=3,width=3120,neon=true)
        assertFalse(custom.isStandard)
        assertEquals(custom,Config.fromJson(custom.toJson()))
    }

    @Test fun frameBucketsRetainHitches() {
        val f=Diagnostics.frames(List(1110){.01}+.12)!!
        assertEquals(1000,f.count)
        assertEquals(1,f.stalls)
        assertEquals(120.0,f.trace.max(),.001)
        assertEquals(1/.12,f.tail!!,.001)
        assertTrue(f.low<f.fps)
        assertTrue(f.trace.size<=120)
        assertNull(Diagnostics.frames(List(300){.01})!!.tail)
        assertNull(Diagnostics.frames(listOf(1.0,0.0,1.0)))
    }

    @Test fun medianReferenceNeedsIndependentDrains() {
        assertEquals(3.0,Diagnostics.median(listOf(4.0,2.0,100.0,1.0)),0.0)
        val r=RunData(JSONObject().put("id","r").put("mode","QUICK"),emptyList(),emptyList(),emptyList())
        assertNull(Diagnostics.pooled(listOf(r,r,r)))
        val s=Scoring.summarize(r,1,Baseline.provisional(Profile.TORTURE))
        assertNull(Diagnostics.efficiency(s))
        assertNull(Diagnostics.prediction(s))
        val full=s.copy(firstLevel=100,lastLevel=80,runtimeMin=30.0,energyWh=2.0,performance=1000)
        assertEquals(150.0,Diagnostics.prediction(full)!!,.01)
        assertEquals(250.0,Diagnostics.efficiency(full)!!,.01)
        assertNull(Diagnostics.efficiency(full.copy(coolingMin=1.0)))
    }
}
