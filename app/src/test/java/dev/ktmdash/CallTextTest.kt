package dev.ktmdash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallTextTest {

    @Test fun personWinsOverTitle() {
        assertEquals("Asha", CallText.callerName("", "", "Asha", appLabel = "WhatsApp"))
    }

    @Test fun whatsAppNameInTitle() {
        assertEquals("Asha", CallText.callerName("Asha", "Incoming voice call", null, appLabel = "WhatsApp"))
    }

    @Test fun whatsAppNameInText() {
        assertEquals("Ravi K", CallText.callerName("WhatsApp", "Ravi K", null, appLabel = "WhatsApp"))
        assertEquals("Ravi K", CallText.callerName("Incoming video call", "Ravi K", null, appLabel = "WhatsApp"))
    }

    @Test fun appNameTitleIsNeverTheCaller() {
        // Label from Prefs is "Teams", title says "Microsoft Teams": the name is in the text.
        assertEquals("Priya Sharma", CallText.callerName("Microsoft Teams", "Priya Sharma", null, appLabel = "Teams"))
        assertEquals("Ravi K", CallText.callerName("WhatsApp Business", "Ravi K", null, appLabel = "WhatsApp"))
    }

    @Test fun teamsWordings() {
        assertEquals("Priya Sharma", CallText.callerName("Priya Sharma is calling you", "", null, appLabel = "Microsoft Teams"))
        assertEquals("Priya Sharma", CallText.callerName("Microsoft Teams", "Incoming call from Priya Sharma", null, appLabel = "Microsoft Teams"))
    }

    @Test fun peopleListBeforeTitle() {
        assertEquals("Mom", CallText.callerName("Ongoing call", "", null, listOf("Mom")))
    }

    @Test fun fallsBackToApp() {
        assertEquals("WhatsApp call", CallText.callerName("WhatsApp", "Incoming voice call", null, appLabel = "WhatsApp"))
    }

    @Test fun callPhrases() {
        assertTrue(CallText.isCallPhrase("Incoming voice call"))
        assertTrue(CallText.isCallPhrase("Ongoing call · 0:42"))
        assertTrue(CallText.isCallPhrase("Calling…"))
        assertFalse(CallText.isCallPhrase("Call me later"))
        assertFalse(CallText.isCallPhrase("Callum"))
        assertTrue(CallText.looksLikeCall("Asha", "Incoming voice call"))
        assertFalse(CallText.looksLikeCall("Asha", "Call me when you reach"))
    }

    @Test fun answerAndEndButtons() {
        assertEquals(1 to 0, CallText.actions(listOf("Decline", "Answer")))
        assertEquals(null to 0, CallText.actions(listOf("Hang up")))
        assertEquals(0 to 1, CallText.actions(listOf("Accept", "Reject")))
    }
}
