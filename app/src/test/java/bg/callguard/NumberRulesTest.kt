package bg.callguard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NumberRulesTest {

    private val defaults = Settings()

    private fun allowed(number: String?, contact: Boolean = false, s: Settings = defaults) =
        NumberRules.decide(number, contact, s).allow

    @Test fun normalizeKeepsDigitsAndLeadingPlus() {
        assertEquals("+359888123456", NumberRules.normalize("+359 88 812 3456"))
        assertEquals("+442079460000", NumberRules.normalize("(+44) 20-7946-0000"))
        assertEquals("0888123", NumberRules.normalize("0888+123"))
        assertEquals("", NumberRules.normalize("anonymous"))
        assertEquals("", NumberRules.normalize("+"))
        assertEquals("", NumberRules.normalize(null))
    }

    @Test fun sipDomainAndParametersAreIgnored() {
        assertEquals("+447700900123", NumberRules.stripSipParts("+447700900123@ims.mnc001.mcc284.3gppnetwork.org"))
        assertEquals("0888123456", NumberRules.stripSipParts("0888123456;user=phone"))
        assertEquals("+447700900123", NumberRules.normalize("+447700900123@ims.mnc001.mcc284.3gppnetwork.org"))
        assertEquals("0888123456", NumberRules.normalize("0888123456@ims.mnc005.mcc284.3gppnetwork.org;user=phone"))
        assertFalse(allowed("+447700900123@ims.mnc001.mcc284.3gppnetwork.org"))
        assertTrue(allowed("+359888123456@ims.mnc001.mcc284.3gppnetwork.org"))
    }

    @Test fun bulgarianInternationalFormatIsAllowed() {
        assertEquals(Origin.BULGARIA, NumberRules.origin("+359 88 812 3456"))
        assertTrue(allowed("+359 88 812 3456"))
        assertTrue(allowed("00359888123456"))
    }

    @Test fun nationalAndShortNumbersAreAllowed() {
        assertEquals(Origin.LOCAL, NumberRules.origin("0888123456"))
        assertTrue(allowed("0888123456"))
        assertTrue(allowed("112"))
        assertTrue(allowed("150"))
    }

    @Test fun foreignNumbersAreRejected() {
        assertEquals(Origin.FOREIGN, NumberRules.origin("+442079460000"))
        assertFalse(allowed("+442079460000"))
        assertFalse(allowed("0049301234567"))
        // +351 (Португалия) започва като +35, но не е България.
        assertFalse(allowed("+351912345678"))
    }

    @Test fun foreignContactDependsOnSetting() {
        assertTrue(allowed("+442079460000", contact = true))
        assertFalse(allowed("+442079460000", contact = true, s = Settings(allowContacts = false)))
    }

    @Test fun hiddenAndEmptyFollowSetting() {
        assertEquals(Origin.HIDDEN, NumberRules.origin(null))
        assertTrue(allowed(null))
        assertTrue(allowed(""))
        assertFalse(allowed(null, s = Settings(allowHidden = false)))
        assertFalse(allowed("", s = Settings(allowHidden = false)))
    }

    @Test fun disabledFilterAllowsEverything() {
        val off = Settings(enabled = false, allowHidden = false)
        assertTrue(allowed("+442079460000", s = off))
        assertTrue(allowed(null, s = off))
    }

    @Test fun contactCheckOnlyWhenItMatters() {
        assertTrue(NumberRules.needsContactCheck("+442079460000", defaults))
        assertFalse(NumberRules.needsContactCheck("+359888123456", defaults))
        assertFalse(NumberRules.needsContactCheck("+442079460000", Settings(allowContacts = false)))
    }
}
