package app.flatline

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GpuTest {
    @Test fun lateFramesCannotEnterNextPhase() {
        val first = Gpu.Phase(Gpu.Job.SCENE, 1440)
        first.record(.05)
        val saved = first.finish()
        val second = Gpu.Phase(Gpu.Job.COMPUTE, 1440)
        first.record(.1)
        first.fail("late error")
        second.record(784.0)
        assertEquals(listOf(.05), saved)
        assertEquals(saved, first.finish())
        assertEquals(listOf(784.0), second.finish())
    }

    @Test fun failedWaitDiscardsPartialPhase() {
        val phase = Gpu.Phase(Gpu.Job.SCENE, 1440)
        repeat(10) { phase.record(.05) }
        phase.fail("GPU timeout")
        assertTrue(phase.finish().isEmpty())
        assertEquals("GPU timeout", phase.failure)
    }

    @Test fun frameTimeIncludesSlowFramesButSkipsWarmup() {
        val (fps, low) = Gpu.fps(List(11) { 1.0 } + List(99) { .01 } + .05)!!
        assertEquals(100 / 1.04, fps, 1e-8)
        assertEquals(20.0, low, 1e-8)
    }

    @Test fun reproduceQuickGpuScore() {
        val results = mapOf(Metric.GPU_SCENE to 20.0, Metric.GPU_LOW to 11.7,
            Metric.GPU_COMPUTE to 784.0, Metric.VK_SCENE to 27.1, Metric.BURN_GPU to 11.8)
        fun score(rays: Double): Int? {
            val measures = (results + (Metric.VK_RAYS to rays)).map { (metric, v) -> Measure(100, 1, metric, v) }
            val run = RunData(JSONObject().put("mode", "QUICK"), emptyList(), measures, listOf(Event(200, "end", "finished")))
            return Scoring.summarize(run, 1, Baseline.provisional(Profile.TORTURE)).groups["GPU"]
        }
        assertEquals(409, score(51.2))
        assertEquals(409, score(1.0))
    }
}
