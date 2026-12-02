package com.avoenix.app.notifrules

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class NotifMatcherTest {
    private fun m(r: NotifRule, e: NotifEvent = event()) = NotifMatcher.matches(r, e)
    private fun one(c: MatchCondition, e: NotifEvent = event()) = m(rule(conds = listOf(c)), e)

    @Test fun `title only and text only`() {
        assertTrue(one(cond(MatchField.TITLE, terms = arrayOf("invoice")), event(title = "New Invoice #42")))
        assertFalse(one(cond(MatchField.TITLE, terms = arrayOf("invoice")), event(title = "Hello", text = "invoice")))
        assertTrue(one(cond(MatchField.TEXT, terms = arrayOf("invoice")), event(text = "your invoice is ready")))
        assertFalse(one(cond(MatchField.TEXT, terms = arrayOf("invoice")), event(title = "invoice", text = "nothing")))
    }

    @Test fun `title or text`() {
        val c = cond(MatchField.EITHER, terms = arrayOf("invoice"))
        assertTrue(one(c, event(title = "invoice", text = null))); assertTrue(one(c, event(title = null, text = "an invoice"))); assertFalse(one(c, event(title = "a", text = "b")))
    }

    @Test fun `case sensitivity`() {
        assertTrue(one(cond(terms = arrayOf("OTP")), event(text = "your otp is 1234")))
        assertFalse(one(cond(terms = arrayOf("OTP"), cs = true), event(text = "your otp is 1234")))
    }

    @Test fun `exact, starts with, ends with`() {
        assertTrue(one(cond(MatchField.TITLE, MatchOp.EQUALS, "Bank"), event(title = "bank"))); assertFalse(one(cond(MatchField.TITLE, MatchOp.EQUALS, "Bank"), event(title = "Bank alert")))
        assertTrue(one(cond(MatchField.TEXT, MatchOp.STARTS_WITH, "Your code"), event(text = "your code is 5"))); assertFalse(one(cond(MatchField.TEXT, MatchOp.STARTS_WITH, "code"), event(text = "your code is 5")))
        assertTrue(one(cond(MatchField.TEXT, MatchOp.ENDS_WITH, "is 5"), event(text = "your code is 5"))); assertFalse(one(cond(MatchField.TEXT, MatchOp.ENDS_WITH, "is 6"), event(text = "your code is 5")))
    }

    @Test fun `several terms, any or all`() {
        assertTrue(one(cond(terms = arrayOf("urgent", "asap"), mode = TermsMode.ANY), event(text = "please reply asap")))
        assertFalse(one(cond(terms = arrayOf("urgent", "asap"), mode = TermsMode.ALL), event(text = "please reply asap")))
        assertTrue(one(cond(terms = arrayOf("urgent", "asap"), mode = TermsMode.ALL), event(text = "urgent: reply asap")))
    }

    @Test fun `AND and OR across conditions`() {
        val cs = listOf(cond(MatchField.TITLE, terms = arrayOf("bank")), cond(MatchField.TEXT, terms = arrayOf("otp")))
        assertTrue(m(rule(conds = cs, combine = Combine.ALL), event(title = "Bank", text = "OTP 1"))); assertFalse(m(rule(conds = cs, combine = Combine.ALL), event(title = "Bank", text = "hi")))
        assertTrue(m(rule(conds = cs, combine = Combine.ANY), event(title = "Bank", text = "hi"))); assertFalse(m(rule(conds = cs, combine = Combine.ANY), event(title = "x", text = "y")))
    }

    @Test fun `patterns with star and question mark`() {
        val p = { pat: String -> cond(MatchField.TEXT, MatchOp.PATTERN, pat) }
        assertTrue(one(p("code ?????"), event(text = "CODE 12345"))); assertFalse(one(p("code ?????"), event(text = "code 1234")))
        assertTrue(one(p("*invoice*"), event(text = "the invoice arrived"))); assertFalse(one(p("*invoice*"), event(text = "receipt")))
        assertTrue(one(p("a*b*c"), event(text = "a-b-c"))); assertFalse(one(p("a*b*c"), event(text = "acb")))
        assertTrue(NotifMatcher.glob("*", "anything*here", false))          // a literal star in the notification is just text
    }

    @Test fun `a pathological pattern stays fast`() {
        val t0 = System.nanoTime()
        assertFalse(NotifMatcher.glob("*a".repeat(99) + "*b", "a".repeat(2000), false))
        assertTrue("took too long", (System.nanoTime() - t0) / 1_000_000 < 2000)
    }

    @Test fun `app filter`() {
        val r = rule(apps = setOf("com.mail"), conds = listOf(cond(terms = arrayOf("hello"))))
        assertFalse(m(r, event(pkg = "com.chat", text = "hello"))); assertTrue(m(r, event(pkg = "com.mail", text = "hello")))
    }

    @Test fun `missing, blank and redacted content never matches`() {
        val c = cond(MatchField.TEXT, terms = arrayOf("x"))
        assertFalse(one(c, event(text = null))); assertFalse(one(c, event(text = ""))); assertFalse(one(c, event(text = "   ")))
        assertFalse(one(cond(MatchField.EITHER, terms = arrayOf("x")), event(title = null, text = null)))
        assertFalse(one(cond(terms = arrayOf("")), event(text = "x"))); assertFalse(one(MatchCondition(MatchField.EITHER, MatchOp.CONTAINS, emptyList()), event(text = "x")))
    }

    @Test fun `no conditions with an app matches anything`() = assertTrue(m(rule(apps = setOf("com.chat"), conds = emptyList()), event(title = null, text = null)))
    @Test fun `accented letters ignore case`() = assertTrue(one(cond(MatchField.TEXT, terms = arrayOf("café")), event(text = "Un CAFÉ s'il vous plaît")))
    @Test fun `fields are capped before matching`() {
        val c = cond(MatchField.TEXT, terms = arrayOf("needle"))
        assertFalse(one(c, event(text = "x".repeat(5000) + "needle"))); assertTrue(one(c, event(text = "x".repeat(100) + "needle")))
    }

    /** 4,048 cases computed by the independent Python reference (tools/notif-checks). */
    @Test fun `golden vectors from the reference implementation`() {
        val arr = JSONArray(javaClass.getResourceAsStream("/notif/matcher_vectors.json")!!.bufferedReader().readText())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i); val r = o.getJSONObject("rule"); val e = o.getJSONObject("event")
            val cs = r.getJSONArray("conds"); val c0 = cs.getJSONObject(0)
            val ts = c0.getJSONArray("terms"); val condition = MatchCondition(MatchField.valueOf(c0.getString("field")), MatchOp.valueOf(c0.getString("op")), (0 until ts.length()).map { ts.getString(it) }, TermsMode.valueOf(c0.getString("mode")), c0.getBoolean("cs"))
            val ev = event(title = if (e.isNull("title")) null else e.getString("title"), text = if (e.isNull("text")) null else e.getString("text"))
            assertEquals("vector $i", o.getBoolean("expected"), NotifMatcher.matches(rule(conds = listOf(condition)), ev))
        }
        assertTrue(arr.length() > 1000)
    }
}
