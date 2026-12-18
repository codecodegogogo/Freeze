package com.aistra.hail.xposed

import androidx.preference.PreferenceManager
import com.aistra.hail.HailApp
import com.aistra.hail.app.AppInfo
import com.aistra.hail.app.HailData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, application = HailApp::class)
class MiPushSettingsProviderTest {
    @Test
    fun publishedPolicyTracksTagMovesAndTagSwitchesWithoutRestart() {
        val application = RuntimeEnvironment.getApplication()
        val preferences = PreferenceManager.getDefaultSharedPreferences(application)
        val provider = Robolectric.buildContentProvider(MiPushSettingsProvider::class.java)
            .create()
            .get()
        val originalApps = HailData.checkedList.toList()
        val originalTags = HailData.tags.toList()
        preferences.edit().clear().commit()
        try {
            HailData.checkedList.clear()
            HailData.tags.clear()
            HailData.tags += "Default" to 0
            HailData.tags += "Muted" to 42
            val target = AppInfo("com.example.moving", tagIdList = mutableListOf(0))
            HailData.checkedList += target
            setDisabledTagIds(preferences, setOf("42"))
            XposedSettingsSync.prepare(application)
            XposedSettingsSync.update(true)

            fun isEnabled() = provider.call(
                MiPushPreferences.METHOD_IS_ENABLED_FOR_PACKAGE,
                target.packageName,
                null,
            )!!.getBoolean(MiPushPreferences.KEY_ENABLED_FOR_PACKAGE)

            fun revision() = provider.call(
                MiPushPreferences.METHOD_GET_POLICY,
                null,
                null,
            )!!.getLong(MiPushPreferences.KEY_POLICY_REVISION)

            assertTrue(isEnabled())
            val originalRevision = revision()
            target.tagIdList.clear()
            target.tagIdList += 42
            XposedSettingsSync.updateMiPushTagSettings(HailData.mipushEnhance)
            assertFalse(
                "policy snapshot after tag move: ${provider.call(MiPushPreferences.METHOD_GET_POLICY, null, null)}; " +
                    "settings=${preferences.all}; tags=${HailData.tags}; appTags=${target.tagIdList}",
                isEnabled(),
            )
            assertTrue(revision() > originalRevision)

            setDisabledTagIds(preferences, emptySet())
            XposedSettingsSync.updateMiPushTagSettings(HailData.mipushEnhance)
            assertTrue(isEnabled())

            setDisabledTagIds(preferences, setOf("42"))
            target.tagIdList.clear()
            target.tagIdList += 0
            XposedSettingsSync.updateMiPushTagSettings(HailData.mipushEnhance)
            assertTrue(isEnabled())
        } finally {
            HailData.checkedList.clear()
            HailData.checkedList.addAll(originalApps)
            HailData.tags.clear()
            HailData.tags.addAll(originalTags)
            preferences.edit().clear().commit()
        }
    }

    @Test
    fun providerReadsPublishedGlobalState() {
        val application = RuntimeEnvironment.getApplication()
        val preferences = PreferenceManager.getDefaultSharedPreferences(application)
        val provider = Robolectric.buildContentProvider(MiPushSettingsProvider::class.java)
            .create()
            .get()
        XposedSettingsSync.prepare(application)

        preferences.edit().clear().commit()
        XposedSettingsSync.update(false)
        assertFalse(
            provider.call(MiPushPreferences.METHOD_IS_ENABLED, null, null)!!
                .getBoolean(MiPushPreferences.KEY_ENABLED, true),
        )

        XposedSettingsSync.update(true)
        assertTrue(
            provider.call(MiPushPreferences.METHOD_IS_ENABLED, null, null)!!
                .getBoolean(MiPushPreferences.KEY_ENABLED, false),
        )
    }

    private fun setDisabledTagIds(
        preferences: android.content.SharedPreferences,
        disabledTagIds: Set<String>,
    ) {
        preferences.edit().putStringSet("mipush_disabled_tags", disabledTagIds).commit()
    }

    @Test
    fun fullPolicySnapshotCombinesGlobalAndTagRulesAndMatchesBroadcastRevision() {
        val application = RuntimeEnvironment.getApplication()
        val preferences = PreferenceManager.getDefaultSharedPreferences(application)
        val provider = Robolectric.buildContentProvider(MiPushSettingsProvider::class.java)
            .create()
            .get()
        val originalApps = HailData.checkedList.toList()
        val originalTags = HailData.tags.toList()
        preferences.edit().clear().commit()
        try {
            HailData.checkedList.clear()
            HailData.tags.clear()
            HailData.tags += "Default" to 0
            HailData.tags += "Muted" to 42
            HailData.checkedList += AppInfo(
                packageName = "com.example.tag-muted",
                tagIdList = mutableListOf(0, 42),
            )
            HailData.checkedList += AppInfo(
                packageName = "com.example.tag-enabled",
                tagIdList = mutableListOf(0),
            )
            setDisabledTagIds(preferences, setOf("42"))
            // Legacy app overrides must neither mute enabled tags nor bypass muted tags.
            preferences.edit()
                .putBoolean("mipush_app_override:com.example.tag-muted", true)
                .putBoolean("mipush_app_override:com.example.tag-enabled", false)
                .putBoolean("mipush_app_override:com.example.not-on-home", false)
                .commit()
            assertEquals(
                setOf("com.example.tag-muted"),
                HailData.disabledMiPushPackagesSnapshot(preferences.all),
            )
            XposedSettingsSync.prepare(application)
            XposedSettingsSync.update(true)

            val policy = provider.call(MiPushPreferences.METHOD_GET_POLICY, null, null)!!
            val disabled = policy.getStringArrayList(MiPushPreferences.KEY_DISABLED_PACKAGES)
            assertTrue(policy.getBoolean(MiPushPreferences.KEY_ENABLED, false))
            assertEquals(
                setOf("com.example.tag-muted"),
                disabled?.toSet(),
            )
            assertTrue(policy.getLong(MiPushPreferences.KEY_POLICY_REVISION, -1L) >= 0L)
            assertTrue(
                provider.call(
                    MiPushPreferences.METHOD_IS_ENABLED_FOR_PACKAGE,
                    "com.example.tag-enabled",
                    null,
                )!!.getBoolean(MiPushPreferences.KEY_ENABLED_FOR_PACKAGE, false),
            )

            val openRevision = policy.getLong(MiPushPreferences.KEY_POLICY_REVISION, -1L)
            XposedSettingsSync.update(false)
            val closedPolicy = provider.call(MiPushPreferences.METHOD_GET_POLICY, null, null)!!
            assertFalse(closedPolicy.getBoolean(MiPushPreferences.KEY_ENABLED, true))
            assertTrue(
                closedPolicy.getLong(MiPushPreferences.KEY_POLICY_REVISION, -1L) > openRevision,
            )
            assertFalse(
                provider.call(
                    MiPushPreferences.METHOD_IS_ENABLED_FOR_PACKAGE,
                    "com.example.tag-enabled",
                    null,
                )!!.getBoolean(MiPushPreferences.KEY_ENABLED_FOR_PACKAGE, true),
            )

            val broadcast = shadowOf(application).broadcastIntents.last {
                it.action == MiPushPreferences.ACTION_SETTINGS_CHANGED && it.`package` == "android"
            }
            assertNotNull(broadcast.getStringArrayExtra(MiPushPreferences.KEY_DISABLED_PACKAGES))
            assertEquals(
                closedPolicy.getLong(MiPushPreferences.KEY_POLICY_REVISION, -1L),
                broadcast.getLongExtra(MiPushPreferences.KEY_POLICY_REVISION, -2L),
            )
            assertEquals(
                closedPolicy.getStringArrayList(MiPushPreferences.KEY_DISABLED_PACKAGES)?.toSet(),
                broadcast.getStringArrayExtra(MiPushPreferences.KEY_DISABLED_PACKAGES)?.toSet(),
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
