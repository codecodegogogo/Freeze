package com.aistra.hail.xposed

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import com.aistra.hail.app.HailData
import java.util.Collections
import java.util.LinkedHashSet

internal data class MiPushPolicySnapshot(
    val enabled: Boolean,
    val disabledPackages: Set<String>,
    val revision: Long,
)

/** Serializes and persists the complete source-side MiPush policy before it is published. */
internal object MiPushPolicyStore {
    private const val KEY_INITIALIZED = "mipush_policy_initialized"
    private const val KEY_PUBLISHED_ENABLED = "mipush_policy_enabled"
    private val lock = Any()

    fun publish(
        context: Context,
        enabledOverride: Boolean? = null,
        onPublished: (MiPushPolicySnapshot) -> Unit = {},
    ): MiPushPolicySnapshot = synchronized(lock) {
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        // 同一锁覆盖保存和通知，防止两个发布者交错发送不同版本的完整策略。
        publishLocked(preferences, enabledOverride).also(onPublished)
    }

    fun current(context: Context): MiPushPolicySnapshot = synchronized(lock) {
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val values = preferences.all
        val enabled = values[KEY_PUBLISHED_ENABLED] as? Boolean
        val disabledPackages = values[MiPushPreferences.KEY_DISABLED_PACKAGES] as? Set<*>
        val revision = values[MiPushPreferences.KEY_POLICY_REVISION] as? Long
        if (values[KEY_INITIALIZED] != true || enabled == null || disabledPackages == null ||
            revision == null || revision < 0L
        ) {
            return@synchronized publishLocked(preferences, enabledOverride = null)
        }

        // 不能直接读取界面的全局开关，它可能已修改而新禁用集合尚未发布。
        MiPushPolicySnapshot(
            enabled,
            immutablePackages(disabledPackages.filterIsInstance<String>()),
            revision,
        )
    }

    private fun publishLocked(
        preferences: SharedPreferences,
        enabledOverride: Boolean?,
    ): MiPushPolicySnapshot {
        val settings = preferences.all
        val enabled = enabledOverride ?: (settings[MiPushPreferences.KEY_ENABLED] as? Boolean ?: false)
        val disabledPackages = immutablePackages(HailData.disabledMiPushPackagesSnapshot(settings))
        val previousRevision = ((settings[MiPushPreferences.KEY_POLICY_REVISION] as? Long) ?: 0L)
            .coerceAtLeast(0L)
        // 不复用溢出的版本号，否则接收端会把不同策略误认成同一版本。
        check(previousRevision < Long.MAX_VALUE) { "MiPush policy revision exhausted" }
        val policy = MiPushPolicySnapshot(enabled, disabledPackages, previousRevision + 1L)
        check(
            preferences.edit()
                .putBoolean(MiPushPreferences.KEY_ENABLED, policy.enabled)
                .putBoolean(KEY_PUBLISHED_ENABLED, policy.enabled)
                .putStringSet(MiPushPreferences.KEY_DISABLED_PACKAGES, HashSet(policy.disabledPackages))
                .putLong(MiPushPreferences.KEY_POLICY_REVISION, policy.revision)
                .putBoolean(KEY_INITIALIZED, true)
                .commit(),
        ) { "Cannot persist MiPush policy snapshot" }
        return policy
    }

    private fun immutablePackages(packages: Collection<String>): Set<String> =
        Collections.unmodifiableSet(LinkedHashSet(packages))
}
