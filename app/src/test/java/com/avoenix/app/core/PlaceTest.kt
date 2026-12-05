package com.avoenix.app.core

import org.junit.Assert.*
import org.junit.Test

class PlaceTest {
    @Test fun `encode and parse round trip`() {
        val p = Place(-1.28634, 36.81722, 250, "Home")
        assertEquals(p, Place.parse(p.encode()))
    }

    @Test fun `parse refuses bad input`() {
        assertNull(Place.parse(null)); assertNull(Place.parse("")); assertNull(Place.parse("1,2")); assertNull(Place.parse("a,b,c"))
        assertNull(Place.parse("91,0,200")); assertNull(Place.parse("0,181,200")); assertNull(Place.parse("0,0,50")); assertNull(Place.parse("0,0,9000"))
    }

    @Test fun `a name may be missing and a pipe in it is neutralised`() {
        assertEquals("", Place.parse("1.0,2.0,200")!!.name)
        assertFalse(Place(1.0, 2.0, 200, "a|b").encode().substringAfter('|').contains('|'))
    }

    @Test fun `distance is about right`() {
        assertEquals(0.0, Place.distanceM(1.0, 1.0, 1.0, 1.0), 0.001)
        assertEquals(111_195.0, Place.distanceM(0.0, 0.0, 1.0, 0.0), 300.0)          // one degree of latitude
        assertEquals(1_113.0, Place.distanceM(0.0, 0.0, 0.0, 0.01), 5.0)
    }

    @Test fun `inside and slack`() {
        val p = Place(0.0, 0.0, 200, "")
        assertTrue(p.contains(0.0, 0.0005)); assertFalse(p.contains(0.0, 0.003)); assertTrue(p.contains(0.0, 0.0019, slackM = 40))
    }

    @Test fun `tracker reports the moment of arriving and leaving only`() {
        val t = PlaceTracker(); val p = Place(0.0, 0.0, 200, "")
        assertNull("first fix only sets the start", t.update("f", p, 0.0, 0.01))
        assertNull(t.update("f", p, 0.0, 0.01))
        assertEquals(PlaceTracker.Move.ARRIVED, t.update("f", p, 0.0, 0.0))
        assertNull(t.update("f", p, 0.0, 0.0001))
        assertEquals(PlaceTracker.Move.LEFT, t.update("f", p, 0.0, 0.01))
    }

    @Test fun `an edge that jitters does not flip back and forth`() {
        val t = PlaceTracker(); val p = Place(0.0, 0.0, 200, "")
        t.update("f", p, 0.0, 0.0)
        assertNull("just outside the edge but inside the slack", t.update("f", p, 0.0, 0.0019))
    }

    @Test fun `flows are tracked separately and forgotten`() {
        val t = PlaceTracker(); val p = Place(0.0, 0.0, 200, "")
        t.update("a", p, 0.0, 0.01); t.update("b", p, 0.0, 0.0)
        assertEquals(PlaceTracker.Move.ARRIVED, t.update("a", p, 0.0, 0.0))
        t.forgetExcept(emptySet())
        assertNull("forgotten, so this is a first fix again", t.update("a", p, 0.0, 0.0))
    }
}
