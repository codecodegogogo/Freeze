package com.aistra.hail.xposed

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
class MiPushSettingsProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val providerContext = requireNotNull(context)
        XposedSettingsSync.migrateLegacyPreferences(providerContext)
        val policy = MiPushPolicyStore.current(providerContext)
        return when (method) {
            MiPushPreferences.METHOD_IS_ENABLED -> Bundle().apply {
                putBoolean(MiPushPreferences.KEY_ENABLED, policy.enabled)
            }
            MiPushPreferences.METHOD_IS_ENABLED_FOR_PACKAGE -> Bundle().apply {
                putBoolean(
                    MiPushPreferences.KEY_ENABLED_FOR_PACKAGE,
                    policy.enabled && (arg == null || arg !in policy.disabledPackages),
                )
            }
            MiPushPreferences.METHOD_GET_DISABLED_PACKAGES -> Bundle().apply {
                putStringArrayList(
                    MiPushPreferences.KEY_DISABLED_PACKAGES,
                    ArrayList(policy.disabledPackages),
                )
            }
            MiPushPreferences.METHOD_GET_POLICY -> Bundle().apply {
                putBoolean(MiPushPreferences.KEY_ENABLED, policy.enabled)
                putStringArrayList(
                    MiPushPreferences.KEY_DISABLED_PACKAGES,
                    ArrayList(policy.disabledPackages),
                )
                putLong(MiPushPreferences.KEY_POLICY_REVISION, policy.revision)
            }
            else -> null
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

}
