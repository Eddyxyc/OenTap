package com.oentap.ledger.auto

import com.oentap.ledger.auto.AutoPermissionState.Step
import org.junit.Assert.assertEquals
import org.junit.Test

class AutoPermissionStateTest {
    private val ready = AutoPermissionState(
        hasSources = true, accessibility = true, confirmPanel = true,
        overlay = true, notificationAccess = true, notifications = true
    )

    @Test fun requiresSourcesAndAccessibilityBeforeAllowingSkip() {
        val missing = AutoPermissionState(confirmPanel = true)
        assertEquals(Step.SOURCES, missing.nextStep)
        assertEquals(Step.ACCESSIBILITY, missing.copy(hasSources = true).nextStep)
        assertEquals(Step.SKIP_OPTIONAL, missing.copy(hasSources = true, accessibility = true).nextStep)
        assertEquals(Step.ACCESSIBILITY, ready.copy(accessibility = false).nextStep)
    }

    @Test fun asksAboutOverlayOnlyWhenConfirmingBeforeSave() {
        val noOverlay = ready.copy(overlay = false)
        assertEquals(Step.SKIP_OPTIONAL, noOverlay.nextStep)
        assertEquals(Step.ENABLE, noOverlay.copy(confirmPanel = false).nextStep)
    }

    @Test fun checksReadingAndPostingNotificationsSeparately() {
        assertEquals(Step.SKIP_OPTIONAL, ready.copy(notificationAccess = false).nextStep)
        assertEquals(Step.SKIP_OPTIONAL, ready.copy(notifications = false).nextStep)
        assertEquals(Step.ENABLE, ready.nextStep)
    }

    @Test fun smsNeedsOnlyReceivePermissionAndExplainsOptionalReminders() {
        val sms = ready.copy(hasSources = false, accessibility = false, notificationAccess = false)
        assertEquals(Step.RECEIVE_SMS, sms.smsStep(false))
        assertEquals(Step.ENABLE_SMS, sms.smsStep(true))
        assertEquals(Step.SKIP_OPTIONAL, sms.copy(overlay = false).smsStep(true))
        assertEquals(Step.SKIP_OPTIONAL, sms.copy(notifications = false).smsStep(true))
        assertEquals(Step.ENABLE_SMS, sms.copy(overlay = false, confirmPanel = false).smsStep(true))
        assertEquals(Step.RECEIVE_SMS, sms.copy(overlay = false, notifications = false).smsStep(false))
    }
}
