package com.avoenix.app.core

import com.avoenix.app.core.FlowVars.Op
import org.junit.Assert.*
import org.junit.Test

class FlowVarsTest {
    @Test fun `names`() {
        assertTrue(FlowVars.isValidName("count")); assertTrue(FlowVars.isValidName("a_1"))
        assertFalse(FlowVars.isValidName("1a")); assertFalse(FlowVars.isValidName("")); assertFalse(FlowVars.isValidName("has space")); assertFalse(FlowVars.isValidName("x".repeat(25)))
    }

    @Test fun `split at the first equals`() {
        assertEquals("n" to "a=b", FlowVars.split("n=a=b")); assertEquals("n" to "", FlowVars.split("n="))
        assertNull(FlowVars.split("=x")); assertNull(FlowVars.split("no equals")); assertNull(FlowVars.split("1bad=x"))
    }

    @Test fun `placeholders are replaced and unknown ones are left alone`() {
        val v = mapOf("name" to "Ann", "n" to "3")
        assertEquals("Hi Ann, 3 left", FlowVars.expand("Hi {name}, {n} left", v))
        assertEquals("keep {missing} as typed", FlowVars.expand("keep {missing} as typed", v))
        assertEquals("no braces", FlowVars.expand("no braces", v))
    }

    @Test fun `arithmetic`() {
        assertEquals("7", FlowVars.compute("3+4")); assertEquals("-1", FlowVars.compute(" 3 - 4 ")); assertEquals("12", FlowVars.compute("3*4"))
        assertEquals("2.5", FlowVars.compute("5/2")); assertEquals("4", FlowVars.compute("8/2")); assertEquals("0.5", FlowVars.compute("1/2"))
        assertEquals("5/0", FlowVars.compute("5/0")); assertEquals("hello", FlowVars.compute("hello")); assertEquals("1+2+3", FlowVars.compute("1+2+3"))
    }

    @Test fun `counting up with a variable`() {
        val vars = HashMap<String, String>(); FlowVars.put(vars, "n", "0")
        repeat(3) { FlowVars.put(vars, "n", FlowVars.resolve("{n}+1", vars)) }
        assertEquals("3", vars["n"])
    }

    @Test fun `variable count and value length are capped`() {
        val vars = HashMap<String, String>()
        repeat(FlowVars.MAX_VARS) { assertTrue(FlowVars.put(vars, "v$it", "x")) }
        assertFalse(FlowVars.put(vars, "one_more", "x")); assertTrue("an existing one can still change", FlowVars.put(vars, "v0", "y"))
        FlowVars.put(vars, "v1", "z".repeat(2000)); assertEquals(FlowVars.MAX_VALUE, vars["v1"]!!.length)
        assertFalse(FlowVars.put(vars, "bad name", "x"))
    }

    @Test fun `equals ignores case and compares numbers as numbers`() {
        val v = mapOf("a" to "Yes", "n" to "3.0")
        assertTrue(FlowVars.test(Op.EQUALS, "a=yes", v)); assertTrue(FlowVars.test(Op.EQUALS, "n=3", v)); assertFalse(FlowVars.test(Op.EQUALS, "a=no", v))
    }

    @Test fun `contains greater and less`() {
        val v = mapOf("t" to "Total: 42 USD", "n" to "10")
        assertTrue(FlowVars.test(Op.CONTAINS, "t=42", v)); assertFalse(FlowVars.test(Op.CONTAINS, "t=", v))
        assertTrue(FlowVars.test(Op.GREATER, "n=9", v)); assertFalse(FlowVars.test(Op.GREATER, "n=10", v)); assertTrue(FlowVars.test(Op.LESS, "n=11", v))
        assertFalse("text is not a number", FlowVars.test(Op.GREATER, "t=1", v))
    }

    @Test fun `a variable that was never set is empty and the other side may use variables`() {
        assertTrue(FlowVars.test(Op.EQUALS, "unset=", emptyMap())); assertFalse(FlowVars.test(Op.EQUALS, "unset=x", emptyMap()))
        assertTrue(FlowVars.test(Op.EQUALS, "a={b}", mapOf("a" to "5", "b" to "5")))
        assertFalse("a malformed spec is false", FlowVars.test(Op.EQUALS, "nothing", emptyMap()))
    }
}
