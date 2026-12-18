package com.aistra.hail.app

import androidx.preference.PreferenceManager
import com.aistra.hail.HailApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun disabledMiPushPackagesFollowActiveAssignedTagsOnly() {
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
            HailData.tags += "Muted too" to 43
            HailData.tags += "Unrelated" to 99
            HailData.checkedList += AppInfo(
                packageName = "com.example.enabled",
                tagIdList = mutableListOf(0),
            )
            HailData.checkedList += AppInfo(
                packageName = "com.example.one-disabled-tag",
                tagIdList = mutableListOf(42),
            )
            HailData.checkedList += AppInfo(
                packageName = "com.example.multiple-disabled-tags",
                tagIdList = mutableListOf(0, 42, 43),
            )
            HailData.checkedList += AppInfo(
                packageName = "com.example.unrelated-disabled-tag",
                tagIdList = mutableListOf(0),
            )
            HailData.checkedList += AppInfo(
                packageName = "com.example.inactive-assignment",
                tagIdList = mutableListOf(123),
            )
            HailData.setTagMiPushEnabled(42, false)
            HailData.setTagMiPushEnabled(43, false)
            HailData.setTagMiPushEnabled(99, false)
            HailData.setTagMiPushEnabled(123, false)

            preferences.edit()
                .putBoolean("mipush_app_override:com.example.enabled", false)
                .putBoolean("mipush_app_override:com.example.one-disabled-tag", true)
                .putBoolean("mipush_app_override:com.example.orphan", false)
                .commit()

            assertTrue(HailData.isMiPushEnabledForPackage("com.example.enabled"))
            assertFalse(HailData.isMiPushEnabledForPackage("com.example.one-disabled-tag"))
            assertFalse(HailData.isMiPushEnabledForPackage("com.example.multiple-disabled-tags"))
            assertTrue(HailData.isMiPushEnabledForPackage("com.example.unrelated-disabled-tag"))
            assertTrue(HailData.isMiPushEnabledForPackage("com.example.inactive-assignment"))

            val expectedDisabledPackages = setOf(
                "com.example.one-disabled-tag",
                "com.example.multiple-disabled-tags",
            )
            assertEquals(expectedDisabledPackages, HailData.disabledMiPushPackagesSnapshot())
            assertTrue(preferences.contains("mipush_app_override:com.example.enabled"))
            assertTrue(preferences.contains("mipush_app_override:com.example.orphan"))

            val snapshotSettings = mapOf(
                "mipush_disabled_tags" to setOf("42", "43", "99", "123"),
                "mipush_app_override:com.example.enabled" to false,
                "mipush_app_override:com.example.one-disabled-tag" to true,
                "mipush_app_override:com.example.stale" to false,
            )
            assertEquals(
                expectedDisabledPackages,
                HailData.disabledMiPushPackagesSnapshot(snapshotSettings),
            )
        } finally {
            HailData.checkedList.clear()
            HailData.checkedList.addAll(originalApps)
            HailData.tags.clear()
            HailData.tags.addAll(originalTags)
            preferences.edit().clear().commit()
        }
    }
}
