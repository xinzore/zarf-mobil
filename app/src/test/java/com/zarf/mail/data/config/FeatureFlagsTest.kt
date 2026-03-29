package com.zarf.mail.data.config

import com.zarf.mail.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureFlagsTest {

    @Test
    fun imapProviderTypes_areRecognized() {
        assertTrue(FeatureFlags.isImapProviderType("imap"))
        assertTrue(FeatureFlags.isImapProviderType("yahoo"))
        assertTrue(FeatureFlags.isImapProviderType("mailru"))
        assertFalse(FeatureFlags.isImapProviderType("google"))
    }

    @Test
    fun coreProviders_alwaysEnabled() {
        assertTrue(FeatureFlags.isProviderEnabled("google"))
        assertTrue(FeatureFlags.isProviderEnabled("microsoft"))
    }

    @Test
    fun imapProviders_followRolloutFlag() {
        assertEquals(BuildConfig.FEATURE_IMAP_ROLLOUT, FeatureFlags.isProviderEnabled("imap"))
        assertEquals(BuildConfig.FEATURE_IMAP_ROLLOUT, FeatureFlags.isProviderEnabled("yandex"))
    }

    @Test
    fun unknownProvider_disabled() {
        assertFalse(FeatureFlags.isProviderEnabled("unknown_provider"))
    }
}
