package dev.tmuxremote

import org.junit.Assert.assertEquals
import org.junit.Test

class SessionListingTest {
    private val alpha = pane(1, "alpha", created = 10, attached = 15)
    private val beta = pane(2, "Beta", created = 40, attached = 50)
    private val gamma = pane(3, "gamma", created = 25, attached = null)
    private val unknown = pane(4, "aardvark", created = null, attached = null)
    private val panes = listOf(gamma, beta, unknown, alpha)

    @Test fun sortsNamesIgnoringCaseAndCreationNewestFirst() {
        assertEquals(listOf("aardvark", "alpha", "Beta", "gamma"),
            listSessions(panes, SessionSort.NAME) { null }.map { it.name })
        assertEquals(listOf("Beta", "gamma", "alpha", "aardvark"),
            listSessions(panes, SessionSort.CREATED) { null }.map { it.name })
    }

    @Test fun countsBothRemoteAttachAndOpeningLocally() {
        val local = mapOf(alpha.ref.sessionKey to 60L, beta.ref.sessionKey to 5L, gamma.ref.sessionKey to 30L)
        val sessions = listSessions(panes, SessionSort.ACCESSED) { local[it] }
        assertEquals(listOf("alpha", "Beta", "gamma", "aardvark"), sessions.map { it.name })
        assertEquals(listOf(60L, 50L, 30L, null), sessions.map { it.accessedAt })
    }

    @Test fun resolvesTiesByNameAndKeepsWindowsInTmuxOrder() {
        val second = alpha.copy(ref = alpha.ref.copy(window = "@1", pane = "%1"), windowIndex = 3)
        val split = alpha.copy(ref = alpha.ref.copy(pane = "%2"), paneIndex = 1)
        val sessions = listSessions(listOf(second, split, beta, alpha), SessionSort.ACCESSED) { 100 }
        assertEquals(listOf("alpha", "Beta"), sessions.map { it.name })
        assertEquals(listOf(listOf(split, alpha), listOf(second)), sessions.first().windows)
    }

    @Test fun layoutTabsUseNumericOrderAndDeduplicatePanesWithinEachWindow() {
        val selected = alpha.copy(ref = alpha.ref.copy(window = "@2"), windowIndex = 10, windowName = "later")
        val second = alpha.copy(windowIndex = 2, windowName = "earlier")
        val split = selected.copy(ref = selected.ref.copy(pane = "%5"), paneIndex = 1)
        val otherSession = selected.copy(ref = selected.ref.copy(session = "\$10"))
        val otherServer = selected.copy(ref = selected.ref.copy(server = "100:201"))
        assertEquals(listOf(WindowTab(second.ref.windowKey, 2, "earlier"), WindowTab(selected.ref.windowKey, 10, "later")),
            windowTabs(listOf(selected, split, otherSession, otherServer, second), selected.ref.windowKey))
    }

    @Test fun opensWindowZeroInTheMostRecentlyAccessedSession() {
        val secondWindow = beta.copy(ref = beta.ref.copy(window = "@3", pane = "%3"), windowIndex = 4)
        val listing = listOf(secondWindow, gamma, alpha, beta)
        assertEquals(beta.ref, mostRecentWindow(listing) { null })
        assertEquals(alpha.ref, mostRecentWindow(listing) { if (it == alpha.ref.sessionKey) 80L else null })
    }

    @Test fun usesNewestCreationAndLowestExistingIndexWhenThereIsNoAccessOrWindowZero() {
        val detached = beta.copy(sessionLastAttachedAt = null, windowIndex = 2)
        val laterWindow = detached.copy(ref = detached.ref.copy(window = "@3"), windowIndex = 5)
        assertEquals(detached.ref, mostRecentWindow(listOf(laterWindow, gamma, detached)) { null })
        assertEquals(null, mostRecentWindow(emptyList()) { null })
    }

    @Test fun layoutTabsStillShowOtherWindowsAfterTheCurrentWindowCloses() {
        val closed = alpha.ref.copy(window = "@4")
        assertEquals(listOf(alpha.ref.windowKey), windowTabs(listOf(beta, alpha), closed.windowKey).map { it.key })
    }

    @Test fun moveTargetsExcludeTheSourceWindowAndSessionsThatAlreadyLinkIt() {
        val linked = beta.copy(ref = beta.ref.copy(window = alpha.ref.window, pane = alpha.ref.pane))
        val otherWindow = alpha.copy(ref = alpha.ref.copy(window = "@7", pane = "%8"), windowIndex = 2)
        val split = otherWindow.copy(ref = otherWindow.ref.copy(pane = "%9"), paneIndex = 1)
        val unlinked = gamma.copy(ref = gamma.ref.copy(window = "@8", pane = "%10"))
        val foreign = unknown.copy(ref = unknown.ref.copy(server = "100:201", window = "@9"))
        val listing = listOf(alpha, linked, split, otherWindow, unlinked, foreign)
        assertEquals(listOf(otherWindow, unlinked), paneMoveTargets(listing, alpha.ref))
        assertEquals(listOf(unlinked), windowMoveTargets(listing, alpha.ref))
    }

    @Test fun doesNotInheritVisitAfterTmuxServerRestarts() {
        val restarted = alpha.copy(ref = alpha.ref.copy(server = "100:201"), sessionLastAttachedAt = null)
        val local = mapOf(alpha.ref.sessionKey to 100L)
        assertEquals(null, listSessions(listOf(restarted), SessionSort.ACCESSED) { local[it] }.single().accessedAt)
    }

    private fun pane(id: Int, name: String, created: Long?, attached: Long?) =
        Pane(PaneRef("100:200", "\$$id", "@0", "%0"), name, 0, "shell", 0, "sh",
            PaneGeometry(0, 0, 80, 24, 80, 24, false), created, attached)
}
