package com.example.avgspeed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigatorWidgetStateTest {
    @Test
    fun repeatedForegroundPollOnlyTriggersOneNavigatorEntryAndOneHide() {
        val state = NavigatorWidgetState()
        assertTrue(state.enterNavigator())
        assertFalse(state.enterNavigator())
        assertFalse(state.enterNavigator())
        assertEquals(NavigatorLeaveAction.SCHEDULE_HIDE, state.leaveNavigator(false, false))
        assertEquals(NavigatorLeaveAction.IGNORE, state.leaveNavigator(false, false))
        assertTrue(state.onHideDelayElapsed())
        assertFalse(state.onHideDelayElapsed())
        assertTrue(state.enterNavigator())
        assertFalse(state.enterNavigator())
    }

    @Test
    fun returningToNavigatorCancelsPendingHide() {
        val state = NavigatorWidgetState()
        state.enterNavigator()
        assertEquals(NavigatorLeaveAction.SCHEDULE_HIDE, state.leaveNavigator(false, false))
        assertFalse(state.enterNavigator())
        assertFalse(state.onHideDelayElapsed())
    }

    @Test
    fun manualOverrideCancelsPendingHide() {
        val state = NavigatorWidgetState()
        state.enterNavigator()
        assertEquals(NavigatorLeaveAction.SCHEDULE_HIDE, state.leaveNavigator(false, false))
        assertEquals(
            NavigatorLeaveAction.CANCEL_HIDE_FOR_MANUAL_OVERRIDE,
            state.leaveNavigator(false, true)
        )
        assertFalse(state.onHideDelayElapsed())
    }

    @Test
    fun keyboardDoesNotStartHideDelay() {
        val state = NavigatorWidgetState()
        state.enterNavigator()
        assertEquals(NavigatorLeaveAction.IGNORE, state.leaveNavigator(true, false))
        assertFalse(state.onHideDelayElapsed())
    }
}

class WidgetPositionBoundsTest {
    @Test
    fun negativeSavedCoordinatesAreMovedInsideScreen() {
        assertEquals(WidgetPosition(0, 0), WidgetPositionBounds.clamp(-24, -266, 1024, 600, 180, 110))
    }

    @Test
    fun coordinatesBeyondRightAndBottomAreClamped() {
        assertEquals(WidgetPosition(844, 490), WidgetPositionBounds.clamp(2000, 2000, 1024, 600, 180, 110))
    }

    @Test
    fun oversizedWidgetIsAnchoredAtTopLeft() {
        assertEquals(WidgetPosition(0, 0), WidgetPositionBounds.clamp(100, 100, 100, 80, 180, 110))
    }
}
