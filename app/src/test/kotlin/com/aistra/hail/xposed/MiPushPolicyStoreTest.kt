package com.aistra.hail.xposed

import androidx.preference.PreferenceManager
import com.aistra.hail.HailApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = HailApp::class)
class MiPushPolicyStoreTest {
    @Test
    fun revisionPersistsAndCurrentReadsThePublishedSnapshot() {
        val application = RuntimeEnvironment.getApplication()
        val preferences = PreferenceManager.getDefaultSharedPreferences(application)
        preferences.edit().clear().commit()

        try {
            val open = MiPushPolicyStore.publish(application, enabledOverride = true)
            val closed = MiPushPolicyStore.publish(application, enabledOverride = false)

            assertTrue(closed.revision > open.revision)
            assertEquals(closed.revision, preferences.getLong(MiPushPreferences.KEY_POLICY_REVISION, -1L))
            assertEquals(closed, MiPushPolicyStore.current(application))
        } finally {
            preferences.edit().clear().commit()
        }
    }
}
