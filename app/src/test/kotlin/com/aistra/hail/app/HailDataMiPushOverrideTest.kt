package com.aistra.hail.app

import androidx.preference.PreferenceManager
import com.aistra.hail.HailApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = HailApp::class)
class HailDataMiPushOverrideTest {
    @Test
    fun appSettingOverridesTagRuleAndUnsetAppInheritsTagRule() {
        val preferences = PreferenceManager.getDefaultSharedPreferences(
            RuntimeEnvironment.getApplication(),
        )
        val originalApps = HailData.checkedList.toList()
        val originalTags = HailData.tags.toList()
        preferences.edit().clear().commit()
        try {
            HailData.checkedList.clear()
            HailData.tags.clear()
            HailData.tags += "Default" to 0
            HailData.tags += "Muted" to 42
            HailData.checkedList += AppInfo(
                packageName = "com.example.mipush",
                tagIdList = mutableListOf(0, 42),
            )
            HailData.checkedList += AppInfo(
                packageName = "com.example.inherit",
                tagIdList = mutableListOf(42),
            )
            HailData.setTagMiPushEnabled(42, false)

            assertFalse(HailData.isMiPushEnabledForPackage("com.example.mipush"))
            assertFalse(HailData.isMiPushEnabledForPackage("com.example.inherit"))
            assertNull(HailData.appMiPushOverride("com.example.mipush"))

            HailData.setAppMiPushEnabled("com.example.mipush", true)
            assertEquals(true, HailData.appMiPushOverride("com.example.mipush"))
            assertTrue(HailData.isMiPushEnabledForPackage("com.example.mipush"))
            assertFalse("com.example.mipush" in HailData.disabledMiPushPackagesSnapshot())

            HailData.setAppMiPushEnabled("com.example.mipush", false)
            assertEquals(false, HailData.appMiPushOverride("com.example.mipush"))
            assertFalse(HailData.isMiPushEnabledForPackage("com.example.mipush"))
        } finally {
            HailData.checkedList.clear()
            HailData.checkedList.addAll(originalApps)
            HailData.tags.clear()
            HailData.tags.addAll(originalTags)
            preferences.edit().clear().commit()
        }
    }
}
