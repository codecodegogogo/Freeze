package com.aistra.hail.xposed

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import androidx.preference.PreferenceManager
import com.aistra.hail.app.HailData

class MiPushSettingsProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val appContext = requireNotNull(context)
        return when (method) {
            MiPushPreferences.METHOD_IS_ENABLED -> Bundle().apply {
                putBoolean(
                    MiPushPreferences.KEY_ENABLED,
                    PreferenceManager.getDefaultSharedPreferences(appContext)
                        .getBoolean(MiPushPreferences.KEY_ENABLED, false),
                )
            }
            MiPushPreferences.METHOD_IS_ENABLED_FOR_PACKAGE -> Bundle().apply {
                putBoolean(
                    MiPushPreferences.KEY_ENABLED_FOR_PACKAGE,
                    arg?.let(HailData::isMiPushEnabledForPackage) ?: true,
                )
            }
            MiPushPreferences.METHOD_GET_DISABLED_PACKAGES -> Bundle().apply {
                putStringArrayList(
                    MiPushPreferences.KEY_DISABLED_PACKAGES,
                    ArrayList(HailData.disabledMiPushPackagesSnapshot().toList()),
                )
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
