package bg.callguard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NumberRulesTest {

    private val bg = Countries.DEFAULT
    private val defaults = Settings()

    private fun country(iso: String) = Countries.byIso(iso)!!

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

    @Test fun homeCountryInternationalFormatIsAllowed() {
        assertEquals(Origin.HOME, NumberRules.origin("+359 88 812 3456", bg))
        assertTrue(allowed("+359 88 812 3456"))
        assertTrue(allowed("00359888123456"))
        assertEquals(Reason.HOME, NumberRules.decide("+359888123456", false, defaults).reason)
    }

    @Test fun nationalAndShortNumbersAreAllowed() {
        assertEquals(Origin.LOCAL, NumberRules.origin("0888123456", bg))
        assertTrue(allowed("0888123456"))
        assertTrue(allowed("112"))
        assertTrue(allowed("150"))
    }

    @Test fun foreignNumbersAreRejected() {
        assertEquals(Origin.FOREIGN, NumberRules.origin("+442079460000", bg))
        assertFalse(allowed("+442079460000"))
        assertFalse(allowed("0049301234567"))
        // +351 (Portugal) starts like +35, but is not Bulgaria.
        assertFalse(allowed("+351912345678"))
    }

    @Test fun otherHomeCountryFlipsTheRule() {
        val uk = Settings(home = country("GB"))
        assertTrue(allowed("+442079460000", s = uk))
        assertFalse(allowed("+359888123456", s = uk))
        assertEquals(Origin.LOCAL, NumberRules.origin("02079460000", uk.home))
        assertTrue(allowed("02079460000", s = uk))
    }

    @Test fun sharedCodesAreSplitByTheLongestCode() {
        val us = Settings(home = country("US"))
        assertTrue(allowed("+12025550123", s = us))
        // Canada is in the same +1 zone without its own code, so it counts as "home".
        assertTrue(allowed("+14165550123", s = us))
        // Jamaica (+1 876) is a separate country, even though it is in +1.
        assertFalse(allowed("+18765550123", s = us))
        assertTrue(allowed("+18765550123", s = Settings(home = country("JM"))))
        assertFalse(allowed("+12025550123", s = Settings(home = country("JM"))))
        // Kazakhstan (+7 7…) is not Russia (+7).
        assertFalse(allowed("+77012345678", s = Settings(home = country("RU"))))
        assertTrue(allowed("+79161234567", s = Settings(home = country("RU"))))
    }

    @Test fun countryExitPrefixesAreInternational() {
        val us = country("US")
        assertEquals("+442079460000", NumberRules.canonical("011 44 20 7946 0000", us))
        assertEquals(Origin.FOREIGN, NumberRules.origin("011442079460000", us))
        assertEquals("+442079460000", NumberRules.canonical("0011 44 20 7946 0000", country("AU")))
        assertEquals("+442079460000", NumberRules.canonical("810 44 20 7946 0000", country("RU")))
    }

    @Test fun nationalFormatUsesTheTrunkPrefix() {
        assertEquals("+442079460000", NumberRules.canonical("020 7946 0000", country("GB")))
        assertEquals("+4930123456", NumberRules.canonical("030 123456", country("DE")))
        // Italy has no national prefix: the zero is part of the number.
        assertEquals("+390612345678", NumberRules.canonical("06 1234 5678", country("IT")))
        assertEquals("+79161234567", NumberRules.canonical("8 916 123-45-67", country("RU")))
        assertEquals("+3612345678", NumberRules.canonical("06 1 234 5678", country("HU")))
        // NANP: 10 digits, with or without the leading 1; 7 digits get the country's area code.
        assertEquals("+12025550123", NumberRules.canonical("(202) 555-0123", country("US")))
        assertEquals("+12025550123", NumberRules.canonical("1 202 555 0123", country("US")))
        assertEquals("+18765550123", NumberRules.canonical("555-0123", country("JM")))
        assertEquals("+12025550123", NumberRules.canonical("202 555 0123", country("JM")))
    }

    @Test fun foreignContactDependsOnSetting() {
        assertTrue(allowed("+442079460000", contact = true))
        assertFalse(allowed("+442079460000", contact = true, s = Settings(allowContacts = false)))
    }

    @Test fun hiddenAndEmptyFollowSetting() {
        assertEquals(Origin.HIDDEN, NumberRules.origin(null, bg))
        assertTrue(allowed(null))
        assertTrue(allowed(""))
        assertFalse(allowed(null, s = Settings(allowHidden = false)))
        assertFalse(allowed("", s = Settings(allowHidden = false)))
    }

    @Test fun foreignBlockingOffOnlyStopsTheCountryRule() {
        val off = Settings(enabled = false, allowHidden = false)
        assertTrue(allowed("+442079460000", s = off))
        assertEquals(Reason.FILTER_OFF, NumberRules.decide("+442079460000", false, off).reason)
        // The hidden number rule and the lists also work without blocking by country.
        assertFalse(allowed(null, s = off))
        assertFalse(listed("+442079460000", black = setOf("+44*"), s = off))
        assertFalse(listed("+359888123456", black = setOf("+359888123456"), s = off))
        assertTrue(listed("+442079460000", white = setOf("+44*"), s = off))
    }

    private fun listed(number: String?, white: Set<String> = emptySet(), black: Set<String> = emptySet(),
                       contact: Boolean = false, s: Settings = defaults) =
        NumberRules.decide(number, contact, s, NumberLists(white, black)).allow

    @Test fun canonicalMergesFormatsOfTheSameNumber() {
        assertEquals("+359888123456", NumberRules.canonical("0888 123 456", bg))
        assertEquals("+359888123456", NumberRules.canonical("00359888123456", bg))
        assertEquals("+359888123456", NumberRules.canonical("+359 88 812 3456", bg))
        assertEquals("+442079460000", NumberRules.canonical("0044 20 7946 0000", bg))
        assertEquals("+359112", NumberRules.canonical("112", bg))
        assertEquals("", NumberRules.canonical(null, bg))
    }

    @Test fun listPatternParsesNumbersAndPrefixes() {
        assertEquals("+359888123456", NumberRules.listPattern(" 0888 123 456 ", bg))
        assertEquals("+44*", NumberRules.listPattern("+44 *", bg))
        assertEquals("+359700*", NumberRules.listPattern("0700*", bg))
        assertEquals("+3906*", NumberRules.listPattern("06*", country("IT")))
        assertEquals(null, NumberRules.listPattern("", bg))
        assertEquals(null, NumberRules.listPattern("*", bg))
        assertEquals(null, NumberRules.listPattern("abc", bg))
        assertEquals(null, NumberRules.listPattern("00*", bg))
    }

    @Test fun whitelistAllowsForeignNumbers() {
        assertTrue(listed("+4930123456", white = setOf("+4930123456")))
        assertTrue(listed("0049 30 123456", white = setOf("+4930123456")))
        assertTrue(listed("+4930999999", white = setOf("+49*")))
        assertFalse(listed("+4430123456", white = setOf("+49*")))
    }

    @Test fun blacklistRejectsHomeNumbersInAnyFormat() {
        val black = setOf(NumberRules.listPattern("0888123456", bg)!!)
        assertFalse(listed("+359888123456", black = black))
        assertFalse(listed("0888123456", black = black))
        assertFalse(listed("00359888123456", black = black))
        assertTrue(listed("0888123457", black = black))
        assertFalse(listed("+359700123456", black = setOf("+359700*")))
    }

    @Test fun moreSpecificEntryWins() {
        assertFalse(listed("+442079460000", white = setOf("+44*"), black = setOf("+442079460000")))
        assertTrue(listed("+359888123456", white = setOf("+359888123456"), black = setOf("+359*")))
        assertTrue(listed("+359888123456", white = setOf("+359888*"), black = setOf("+359*")))
        // On a tie the whitelist wins.
        assertTrue(listed("+442079460000", white = setOf("+44*"), black = setOf("+44*")))
    }

    @Test fun blacklistBeatsContactsAndListsSkipHidden() {
        assertFalse(listed("+442079460000", black = setOf("+442079460000"), contact = true))
        assertTrue(listed(null, black = setOf("+44*")))
        assertFalse(listed(null, white = setOf("+44*"), s = Settings(allowHidden = false)))
    }

    @Test fun contactCheckOnlyWhenItMatters() {
        assertTrue(NumberRules.needsContactCheck("+442079460000", defaults))
        assertFalse(NumberRules.needsContactCheck("+359888123456", defaults))
        assertFalse(NumberRules.needsContactCheck("+442079460000", Settings(allowContacts = false)))
        // A number decided by the lists is not looked up in the contacts.
        assertFalse(NumberRules.needsContactCheck("+442079460000", defaults, NumberLists(white = setOf("+44*"))))
    }

    private val onlyContacts = Settings(onlyContacts = true)

    private fun onlyContactsVerdict(number: String?, contact: Boolean = false, s: Settings = onlyContacts,
                                    lists: NumberLists = NumberLists(), readable: Boolean = true) =
        NumberRules.decide(number, contact, s, lists, contactsReadable = readable)

    @Test fun onlyContactsIsOffByDefault() {
        assertFalse(defaults.onlyContacts)
        assertTrue(allowed("+359888123456"))
    }

    @Test fun onlyContactsBlocksStrangersFromAnyCountry() {
        for (n in listOf("+359888123456", "0888123456", "+442079460000")) {
            val v = onlyContactsVerdict(n)
            assertFalse(n, v.allow)
            assertEquals(n, Reason.NOT_CONTACT, v.reason)
        }
        assertEquals(Reason.HOME, onlyContactsVerdict("+359888123456", contact = true).reason)
        assertEquals(Reason.LOCAL, onlyContactsVerdict("0888123456", contact = true).reason)
    }

    @Test fun onlyContactsLetsTheCountryRuleDecideForContacts() {
        assertEquals(Reason.FOREIGN_CONTACT, onlyContactsVerdict("+442079460000", contact = true).reason)
        // A foreign contact without "Allow foreign contacts" is stopped by the country rule.
        val noForeign = onlyContacts.copy(allowContacts = false)
        assertEquals(Reason.FOREIGN, onlyContactsVerdict("+442079460000", contact = true, s = noForeign).reason)
        // Without blocking by country the rule works on its own.
        val off = onlyContacts.copy(enabled = false)
        assertEquals(Reason.NOT_CONTACT, onlyContactsVerdict("+442079460000", s = off).reason)
        assertEquals(Reason.FILTER_OFF, onlyContactsVerdict("+442079460000", contact = true, s = off).reason)
    }

    @Test fun onlyContactsComesAfterTheListsAndHiddenRule() {
        assertEquals(Reason.WHITELIST, onlyContactsVerdict("+442079460000", lists = NumberLists(white = setOf("+44*"))).reason)
        assertEquals(Reason.BLACKLIST,
            onlyContactsVerdict("+359888123456", contact = true, lists = NumberLists(black = setOf("+359888123456"))).reason)
        assertEquals(Reason.HIDDEN_ALLOWED, onlyContactsVerdict(null).reason)
        assertEquals(Reason.HIDDEN, onlyContactsVerdict(null, s = onlyContacts.copy(allowHidden = false)).reason)
    }

    @Test fun onlyContactsAlwaysAllowsShortNumbers() {
        assertTrue(NumberRules.isShort("112", bg))
        assertTrue(NumberRules.isShort("116 000", bg))
        assertFalse(NumberRules.isShort("0888123456", bg))
        assertFalse(NumberRules.isShort("+359112", bg))
        assertFalse(NumberRules.isShort(null, bg))
        for (n in listOf("112", "150", "1888")) {
            assertEquals(n, Reason.LOCAL, onlyContactsVerdict(n).reason)
        }
        // Where even subscribers have up to 6 digits (the Falklands: 5), only the emergency number is short.
        val fk = onlyContacts.copy(home = country("FK"))
        assertFalse(NumberRules.isShort("21234", country("FK")))
        assertEquals(Reason.NOT_CONTACT, onlyContactsVerdict("21234", s = fk).reason)
        assertTrue(onlyContactsVerdict("999", s = fk).allow)
        // The blacklist also applies to short numbers.
        assertFalse(onlyContactsVerdict("150", lists = NumberLists(black = setOf("+359150"))).allow)
    }

    @Test fun onlyContactsLetsCallsThroughWithoutContactsAccess() {
        assertEquals(Reason.HOME, onlyContactsVerdict("+359888123456", readable = false).reason)
        // The country rule works the same as without "Allow only contacts".
        assertEquals(Reason.FOREIGN, onlyContactsVerdict("+442079460000", readable = false).reason)
    }

    @Test fun onlyContactsNeedsAContactCheckUnlessListsOrShort() {
        assertTrue(NumberRules.needsContactCheck("+359888123456", onlyContacts))
        assertTrue(NumberRules.needsContactCheck("0888123456", onlyContacts.copy(enabled = false)))
        assertTrue(NumberRules.needsContactCheck("+442079460000", onlyContacts.copy(allowContacts = false)))
        assertFalse(NumberRules.needsContactCheck("112", onlyContacts))
        assertFalse(NumberRules.needsContactCheck(null, onlyContacts))
        assertFalse(NumberRules.needsContactCheck("+359888123456", onlyContacts, NumberLists(black = setOf("+359*"))))
    }

    @Test fun countryTableIsConsistent() {
        val isos = Countries.ALL.map { it.iso }
        assertEquals(isos.size, isos.toSet().size)
        for (c in Countries.ALL) {
            assertTrue(c.iso, c.iso.length == 2 && c.iso.all { it in 'A'..'Z' })
            assertTrue(c.iso, c.code.isNotEmpty() && c.code.all { it in '0'..'9' })
        }
        assertEquals("BG", Countries.DEFAULT.iso)
        assertEquals("bg", Countries.byIso("bg")!!.iso.lowercase())
        assertNull(Countries.byIso("ZZ"))
    }

    @Test fun forNumberPicksTheLongestCodeAndPrefersHome() {
        assertEquals("GB", Countries.forNumber("+442079460000")!!.iso)
        assertEquals("JM", Countries.forNumber("+18765550123")!!.iso)
        assertEquals("US", Countries.forNumber("+14165550123")!!.iso)
        assertEquals("CA", Countries.forNumber("+14165550123", preferred = country("CA"))!!.iso)
        assertEquals("PT", Countries.forNumber("+351*".removeSuffix("*"))!!.iso)
        assertNull(Countries.forNumber("+4"))
        assertNull(Countries.forNumber("0888123456"))
    }

    @Test fun countryNoticeDoesNotDelayTheVerdictWithAContactCheck() {
        // For the notification, contacts are looked up after the response, not before it.
        assertFalse(NumberRules.needsContactCheck("+43123456789", Settings(enabled = false, showCountry = true)))
    }

    private fun notice(number: String, contact: Boolean = false, s: Settings, lists: NumberLists = NumberLists()) =
        NumberRules.callerNotice(number, contact, NumberRules.decide(number, contact, s, lists), s)

    @Test fun callerNoticeShowsTheCountryOfAnAllowedForeignStranger() {
        val on = Settings(enabled = false, showCountry = true)
        assertEquals(CallerNotice(country("AT"), allowedList = false), notice("+43 1 234 5678", s = on))
        assertEquals(CallerNotice(country("AT"), allowedList = false), notice("0043 1 234 5678", s = on))
        // It is blocked and nobody sees it.
        assertNull(notice("+43 1 234 5678", s = on.copy(enabled = true)))
        // In the whitelist: allowed despite the filter, and the notification says so.
        val white = NumberLists(white = setOf("+43*"))
        assertEquals(CallerNotice(country("AT"), allowedList = true), notice("+4312345678", s = on.copy(enabled = true), lists = white))
    }

    @Test fun callerNoticeSkipsContactsHomeNumbersAndWhenOff() {
        val on = Settings(enabled = false, showCountry = true)
        assertNull(notice("+4312345678", contact = true, s = on))
        assertNull(notice("+359888123456", s = on))
        assertNull(notice("0888123456", s = on))
        assertNull(notice("+4312345678", s = Settings(enabled = false)))
        assertNull(NumberRules.callerNotice(null, false, NumberRules.decide(null, false, on), on))
    }

    @Test fun recentCallsKeepNumbersLetThroughByTheCountryRuleOrAsContacts() {
        fun recent(number: String?, contact: Boolean = false, s: Settings = defaults, lists: NumberLists = NumberLists()) =
            NumberRules.isRecentCall(number, NumberRules.decide(number, contact, s, lists), s.home)
        assertTrue(recent("+359888123456"))
        assertTrue(recent("0888123456"))
        assertTrue(recent("+447700900123", contact = true))
        assertTrue(recent("+447700900123", s = defaults.copy(enabled = false)))
        // Blocked calls are in their own log, and list, hidden and short numbers are not blocked from here.
        assertFalse(recent("+447700900123"))
        assertFalse(recent("+359888123456", lists = NumberLists(white = setOf("+359888123456"))))
        assertFalse(recent(null))
        assertFalse(recent("112"))
        assertFalse(recent("1888"))
    }

    @Test fun pauseLetsEveryCallThroughWithoutLookingAtContacts() {
        val paused = defaults.copy(paused = true, allowHidden = false, onlyContacts = true)
        val lists = NumberLists(black = setOf("+359888123456", "+44*"))
        for (number in listOf("+359888123456", "+447700900123", "+12025550123", null, "")) {
            val v = NumberRules.decide(number, false, paused, lists)
            assertTrue(v.allow)
            assertEquals(Reason.PAUSED, v.reason)
            assertFalse(NumberRules.needsContactCheck(number, paused, lists))
        }
        // Calls during the pause go into "Recent calls" so they can be blocked from there,
        // but not numbers that are already in a list.
        fun recent(number: String?) = NumberRules.isRecentCall(number, NumberRules.decide(number, false, paused, lists), bg, lists)
        assertTrue(recent("+12025550123"))
        assertFalse(recent("+447700900123"))
        assertFalse(recent("+359888123456"))
        assertFalse(recent(null))
        assertFalse(recent("112"))
    }

    @Test fun pauseKeepsTheAllowedListAsTheReason() {
        val paused = defaults.copy(paused = true, showCountry = true)
        val lists = NumberLists(white = setOf("+447700900123"))
        val v = NumberRules.decide("+447700900123", false, paused, lists)
        assertTrue(v.allow)
        assertEquals(Reason.WHITELIST, v.reason)
        assertEquals(true, NumberRules.callerNotice("+447700900123", false, v, paused)?.allowedList)
    }

    @Test fun isListedMatchesExactNumbersAndPrefixesInEitherList() {
        val lists = NumberLists(white = setOf("+359888123456"), black = setOf("+44*"))
        assertTrue(NumberRules.isListed("0888123456", bg, lists))
        assertTrue(NumberRules.isListed("+447700900123", bg, lists))
        assertFalse(NumberRules.isListed("0888123457", bg, lists))
        assertFalse(NumberRules.isListed("", bg, lists))
    }

    private fun scheduled(vararg modes: ScheduleMode) = defaults.copy(schedule = modes.toSet())

    @Test fun allowedListScheduleBlocksEverythingElseButShortNumbers() {
        val s = scheduled(ScheduleMode.ALLOWED_LIST)
        val lists = NumberLists(white = setOf("+447700900123"))
        for (n in listOf("+359888123456", "0888123456", "+12025550123")) {
            val v = NumberRules.decide(n, true, s, lists)
            assertFalse(n, v.allow)
            assertEquals(n, Reason.SCHEDULE, v.reason)
            // Contacts do not help: there is no point looking them up.
            assertFalse(n, NumberRules.needsContactCheck(n, s, lists))
        }
        assertEquals(Reason.WHITELIST, NumberRules.decide("+447700900123", false, s, lists).reason)
        assertEquals(Reason.LOCAL, NumberRules.decide("112", false, s, lists).reason)
        assertEquals(Reason.SCHEDULE, NumberRules.decide(null, false, s, lists).reason)
        assertEquals(Reason.HIDDEN, NumberRules.decide(null, false, s.copy(allowHidden = false), lists).reason)
    }

    @Test fun contactsScheduleLetsContactsThroughTheNormalRules() {
        val s = scheduled(ScheduleMode.LIST_AND_CONTACTS)
        assertEquals(Reason.SCHEDULE, NumberRules.decide("+359888123456", false, s).reason)
        assertEquals(Reason.HOME, NumberRules.decide("+359888123456", true, s).reason)
        assertEquals(Reason.FOREIGN_CONTACT, NumberRules.decide("+442079460000", true, s).reason)
        // A schedule only adds restrictions: a foreign contact without "Allow foreign contacts" is still blocked.
        assertEquals(Reason.FOREIGN, NumberRules.decide("+442079460000", true, s.copy(allowContacts = false)).reason)
        assertEquals(Reason.BLACKLIST,
            NumberRules.decide("+359888123456", true, s, NumberLists(black = setOf("+359888123456"))).reason)
        assertEquals(Reason.LOCAL, NumberRules.decide("150", false, s).reason)
        assertEquals(Reason.SCHEDULE, NumberRules.decide(null, false, s).reason)
        assertTrue(NumberRules.needsContactCheck("+359888123456", s))
        assertFalse(NumberRules.needsContactCheck("112", s))
        assertFalse(NumberRules.needsContactCheck(null, s))
    }

    @Test fun contactsScheduleLetsCallsThroughWithoutContactsAccess() {
        val s = scheduled(ScheduleMode.LIST_AND_CONTACTS)
        assertEquals(Reason.HOME, NumberRules.decide("+359888123456", false, s, contactsReadable = false).reason)
        assertEquals(Reason.FOREIGN, NumberRules.decide("+442079460000", false, s, contactsReadable = false).reason)
        assertEquals(Reason.HIDDEN_ALLOWED, NumberRules.decide(null, false, s, contactsReadable = false).reason)
        // "Whitelist only" does not depend on contacts.
        val strict = scheduled(ScheduleMode.ALLOWED_LIST)
        assertEquals(Reason.SCHEDULE, NumberRules.decide(null, false, strict, contactsReadable = false).reason)
    }

    @Test fun silenceScheduleSilencesWhatWouldRing() {
        val s = scheduled(ScheduleMode.SILENCE_ALL)
        val lists = NumberLists(white = setOf("+447700900123"), black = setOf("+359888000000"))
        for (n in listOf("+359888123456", "+447700900123", null)) {
            val v = NumberRules.decide(n, true, s, lists)
            assertFalse(v.allow)
            assertEquals(Reason.SCHEDULE_SILENCED, v.reason)
        }
        // Blocked calls keep their reason (and the chosen action), and 112 rings.
        assertEquals(Reason.BLACKLIST, NumberRules.decide("+359888000000", false, s, lists).reason)
        assertEquals(Reason.FOREIGN, NumberRules.decide("+12025550123", false, s, lists).reason)
        assertTrue(NumberRules.decide("112", false, s, lists).allow)
        // A silenced call is not allowed: it does not go into "Recent calls" and gets no country notification.
        val v = NumberRules.decide("+359888123456", false, s, lists)
        assertFalse(NumberRules.isRecentCall("+359888123456", v, bg, lists))
    }

    @Test fun silenceAndAFilterTogether() {
        val s = scheduled(ScheduleMode.SILENCE_ALL, ScheduleMode.LIST_AND_CONTACTS)
        assertEquals(Reason.SCHEDULE, NumberRules.decide("+359888123456", false, s).reason)
        assertEquals(Reason.SCHEDULE_SILENCED, NumberRules.decide("+359888123456", true, s).reason)
    }

    @Test fun pauseOverridesSchedules() {
        val s = scheduled(ScheduleMode.ALLOWED_LIST, ScheduleMode.SILENCE_ALL).copy(paused = true)
        assertEquals(Reason.PAUSED, NumberRules.decide("+359888123456", false, s).reason)
        assertEquals(Reason.PAUSED, NumberRules.decide(null, false, s).reason)
        assertFalse(NumberRules.needsContactCheck("+359888123456", s.copy(schedule = setOf(ScheduleMode.LIST_AND_CONTACTS))))
    }

    @Test fun flagIsBuiltFromRegionalIndicators() {
        assertEquals("🇧🇬", Countries.flag("BG"))
    }
}
