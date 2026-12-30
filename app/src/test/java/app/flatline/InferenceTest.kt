package app.flatline

import org.junit.Assert.*
import org.junit.Test

class InferenceTest {
    @Test fun locateAcrossEdges() {
        repeat(96){ i ->
            val tile=SymbolDetector.tile(i%4,i%24,i*7%24,i.toLong())
            assertEquals(Triple(i%4,i%24,i*7%24),SymbolDetector.locate(tile))
        }
    }
    @Test fun samePromptSamePredictions() {
        fun run():List<Char> {
            val m=CaptionModel()
            return "flatline phase 10. battery 90 percent.".map { m.predict(it) }
        }
        val output=run()
        assertTrue(output.distinct().size>4)
        assertEquals(output,run())
    }
}
