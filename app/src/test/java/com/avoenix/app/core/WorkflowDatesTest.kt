package com.avoenix.app.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class WorkflowDatesTest {
    @Test fun datesSurviveSaveAndLoad() {
        val w = Workflow("a", "Flow 1", createdAt = 1_700_000_000_000L, modifiedAt = 1_700_000_500_000L)
        val back = JSONObject(w.toJson().toString()).toWorkflow()
        assertEquals(1_700_000_000_000L, back.createdAt)
        assertEquals(1_700_000_500_000L, back.modifiedAt)
    }

    @Test fun flowsSavedBeforeDatesExistLoadAsUnknown() {
        val old = Workflow("a", "Old").toJson()
        assertFalse(old.has("created"))
        assertFalse(old.has("modified"))
        val back = old.toWorkflow()
        assertEquals(0L, back.createdAt)
        assertEquals(0L, back.modifiedAt)
    }
}
