package app.flatline

import org.junit.Assert.*
import org.junit.Test

class ScienceTest {
    @Test fun syntheticSlice() {
        val ct=Science.Slice()
        assertTrue(ct.reconstruct { false })
        assertTrue(ct.valid())
        val pixels=ct.pixels.copyOf()
        assertTrue(ct.reconstruct { false })
        assertArrayEquals(pixels,ct.pixels,0.0)
        assertFalse(ct.reconstruct { true })
    }
    @Test fun netForce() {
        val g=Science.Gravity()
        assertTrue(g.evaluate { false })
        assertTrue(g.valid())
        for(axis in 0..1) assertEquals(0.0,(0 until 512).sumOf { g.force[it*2+axis] },1e-8)
        assertFalse(g.evaluate { true })
    }
    @Test fun isolatedAndCancellable() {
        val c=Config(phases=sciencePhases,requirePower=true)
        assertEquals(c,Config.fromJson(c.toJson()))
        assertFalse(c.isStandard)
        assertTrue(Profile.entries.all { it.phases.intersect(sciencePhases).isEmpty() })
        assertNull(Science.measure(Phase.GRAVITY,2,10000,{true}){})
        assertTrue(Science.measure(Phase.TOMOGRAPHY,2,500,{false},{})!!.units>0)
    }
    @Test fun powerLimits() {
        val c=Config(phases=sciencePhases,requirePower=true,pauseAt=42)
        val s=Sample(0,70,3900,50.0,34.0,0,0.0,2000,true,true,false,false)
        assertTrue(scienceAllowed(c,s))
        assertFalse(scienceAllowed(c,s.copy(plugged=false)))
        assertFalse(scienceAllowed(c,s.copy(batC=42.0)))
        assertFalse(scienceAllowed(c,s.copy(thermal=3)))
        assertFalse(scienceAllowed(c.copy(requirePower=false),s.copy(plugged=false,level=15)))
    }
}
