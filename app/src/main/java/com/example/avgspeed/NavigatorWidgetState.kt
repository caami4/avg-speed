package com.example.avgspeed

internal enum class NavigatorLeaveAction {
    IGNORE,
    SCHEDULE_HIDE,
    CANCEL_HIDE_FOR_MANUAL_OVERRIDE
}

internal class NavigatorWidgetState {
    private var inSelectedNavigator = false
    private var hidePending = false

    fun enterNavigator(): Boolean {
        val entering = !inSelectedNavigator
        inSelectedNavigator = true
        hidePending = false
        return entering
    }

    fun leaveNavigator(isKeyboard: Boolean, manualOverride: Boolean): NavigatorLeaveAction {
        if (!inSelectedNavigator || isKeyboard) return NavigatorLeaveAction.IGNORE
        if (manualOverride) {
            inSelectedNavigator = false
            hidePending = false
            return NavigatorLeaveAction.CANCEL_HIDE_FOR_MANUAL_OVERRIDE
        }
        if (hidePending) return NavigatorLeaveAction.IGNORE
        hidePending = true
        return NavigatorLeaveAction.SCHEDULE_HIDE
    }

    fun onHideDelayElapsed(): Boolean {
        val shouldHide = hidePending && inSelectedNavigator
        hidePending = false
        if (shouldHide) inSelectedNavigator = false
        return shouldHide
    }

    fun reset() {
        inSelectedNavigator = false
        hidePending = false
    }
}
