package com.bompotis.etesian.glance.cards

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Glance on another ROM (no Etesian launcher) showed no cards: nothing drew or refreshed them (v0.8.0). */
class CardsHostTest {
    @Test fun withoutTheEtesianLauncherGlanceDrawsTheCards() = assertTrue(CardsHost.glanceDraws(desktop = false, launcherInstalled = false))
    @Test fun onADesktopGlanceDrawsTheCards() = assertTrue(CardsHost.glanceDraws(desktop = true, launcherInstalled = true))
    @Test fun withTheEtesianLauncherThePhoneLeavesThemToIt() = assertFalse(CardsHost.glanceDraws(desktop = false, launcherInstalled = true))
}
