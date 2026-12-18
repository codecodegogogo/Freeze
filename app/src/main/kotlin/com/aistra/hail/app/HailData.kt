package com.aistra.hail.app

import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.aistra.hail.BuildConfig
import com.aistra.hail.HailApp.Companion.app
import com.aistra.hail.R
import com.aistra.hail.utils.HFiles
import org.json.JSONArray
import org.json.JSONObject

object HailData {
    const val URL_WHY_FREE_SOFTWARE = "https://www.gnu.org/philosophy/free-software-even-more-important.html"
    const val URL_PROJECT_GITHUB = "https://github.com/codecodegogogo/Freeze"
    const val URL_GITHUB = "https://github.com/aistra0528/Hail"
    const val URL_RELEASES = "$URL_PROJECT_GITHUB/releases"
    const val URL_LATEST_RELEASE_API =
        "https://api.github.com/repos/codecodegogogo/Freeze/releases/latest"
    const val VERSION = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
    private const val KEY_ID = "id"
    const val KEY_TAG = "tag"
    private const val KEY_TAGS = "tags"
    private const val KEY_TAG_WORKING_ACTIONS = "tag_working_actions"
    private const val KEY_MIPUSH_DISABLED_TAGS = "mipush_disabled_tags"
    private const val KEY_PINNED = "pinned"
    private const val KEY_WHITELISTED = "whitelisted"
    const val KEY_PACKAGE = "package"
    const val KEY_FROZEN = "frozen"
    private const val SORT_BY = "sort_by"
    const val SORT_NAME = "name"
    const val SORT_INSTALL = "install"
    const val SORT_UPDATE = "update"
    const val FILTER_USER_APPS = "filter_user_apps"
    const val FILTER_SYSTEM_APPS = "filter_system_apps"
    const val FILTER_FROZEN_APPS = "filter_frozen_apps"
    const val FILTER_UNFROZEN_APPS = "filter_unfrozen_apps"
    const val OWNER = "owner_"
    const val DHIZUKU = "dhizuku_"
    const val SU = "su_"
    const val SHIZUKU = "shizuku_"
    const val ISLAND = "island_"
    const val PRIVAPP = "privapp_"
    const val STOP = "stop"
    const val DISABLE = "disable"
    const val HIDE = "hide"
    const val SUSPEND = "suspend"
    const val WORKING_MODE = "working_mode"
    const val MODE_DEFAULT = "default"
    const val MODE_SHIZUKU_STOP = SHIZUKU + STOP
    const val MODE_SHIZUKU_DISABLE = SHIZUKU + DISABLE
    const val MODE_SHIZUKU_HIDE = SHIZUKU + HIDE
    const val MODE_SHIZUKU_SUSPEND = SHIZUKU + SUSPEND
    const val MODE_SU_STOP = SU + STOP
    const val MODE_SU_DISABLE = SU + DISABLE
    const val MODE_SU_HIDE = SU + HIDE
    const val MODE_SU_SUSPEND = SU + SUSPEND
    const val MODE_DHIZUKU_HIDE = DHIZUKU + HIDE
    const val MODE_DHIZUKU_SUSPEND = DHIZUKU + SUSPEND
    const val MODE_OWNER_HIDE = OWNER + HIDE
    const val MODE_OWNER_SUSPEND = OWNER + SUSPEND
    const val MODE_ISLAND_HIDE = ISLAND + HIDE
    const val MODE_ISLAND_SUSPEND = ISLAND + SUSPEND
    const val MODE_PRIVAPP_STOP = PRIVAPP + STOP
    const val MODE_PRIVAPP_DISABLE = PRIVAPP + DISABLE
    // The stored value remains permission + action so existing installs and execution dispatch stay compatible.
    val WORKING_PERMISSION_VALUES = listOf(MODE_DEFAULT, SHIZUKU, SU, DHIZUKU, OWNER, ISLAND, PRIVAPP)
    private val WORKING_ACTION_VALUES = listOf(STOP, DISABLE, HIDE, SUSPEND)
    const val BIOMETRIC_LOGIN = "biometric_login"
    const val APP_THEME = "app_theme"
    const val FOLLOW_SYSTEM = "follow_system"
    const val THEME_LIGHT = "theme_light"
    const val THEME_DARK = "theme_dark"
    val APP_THEME_VALUES = listOf(FOLLOW_SYSTEM, THEME_LIGHT, THEME_DARK)
    const val CALENDAR_DISGUISE = "calendar_disguise"
    const val HOME_FONT_SIZE = "home_font_size_f"
    const val TEXTLESS_MODE = "textless_mode"
    const val HAPTIC_FEEDBACK = "haptic_feedback"
    const val FLOATING_NAVIGATION_BAR = "floating_navigation_bar"
    const val ACTION_BUTTON_POSITION = "action_button_position"
    const val ACTION_BUTTON_BOTTOM_BAR = "bottom_bar"
    const val ACTION_BUTTON_BOTTOM_RIGHT = "bottom_right"
    val ACTION_BUTTON_POSITION_VALUES = listOf(ACTION_BUTTON_BOTTOM_BAR, ACTION_BUTTON_BOTTOM_RIGHT)
    const val HOME_ICON_COUNT = "home_icon_count"
    const val FUZZY_SEARCH = "fuzzy_search"
    const val MIPUSH_ENHANCE = "mipush_enhance"
    const val ON_DEMAND_UNFREEZE = "on_demand_unfreeze"
    const val KEY_APP_OPERATIONS = "app_operations"
    const val DEFAULT_BIOMETRIC_LOGIN = false
    const val DEFAULT_CALENDAR_DISGUISE = false
    const val DEFAULT_TEXTLESS_MODE = false
    const val DEFAULT_HAPTIC_FEEDBACK = true
    const val DEFAULT_FLOATING_NAVIGATION_BAR = false
    const val DEFAULT_ACTION_BUTTON_POSITION = ACTION_BUTTON_BOTTOM_RIGHT
    const val DEFAULT_FUZZY_SEARCH = false
    const val DEFAULT_MIPUSH_ENHANCE = false
    const val DEFAULT_ON_DEMAND_UNFREEZE = false

    private val sp = PreferenceManager.getDefaultSharedPreferences(app)
    val sortBy get() = sp.getString(SORT_BY, SORT_NAME)
    val filterUserApps get() = sp.getBoolean(FILTER_USER_APPS, true)
    val filterSystemApps get() = sp.getBoolean(FILTER_SYSTEM_APPS, false)
    val filterFrozenApps get() = sp.getBoolean(FILTER_FROZEN_APPS, true)
    val filterUnfrozenApps get() = sp.getBoolean(FILTER_UNFROZEN_APPS, true)
    val workingMode get() = sp.getString(WORKING_MODE, MODE_DEFAULT)!!
    val biometricLogin get() = sp.getBoolean(BIOMETRIC_LOGIN, DEFAULT_BIOMETRIC_LOGIN)
    val calendarDisguise get() = sp.getBoolean(CALENDAR_DISGUISE, DEFAULT_CALENDAR_DISGUISE)
    val appTheme get() = sp.getString(APP_THEME, FOLLOW_SYSTEM)!!
    val homeFontSize get() = sp.getFloat(HOME_FONT_SIZE, 14f)
    val textlessMode get() = sp.getBoolean(TEXTLESS_MODE, DEFAULT_TEXTLESS_MODE)
    val hapticFeedback get() = sp.getBoolean(HAPTIC_FEEDBACK, DEFAULT_HAPTIC_FEEDBACK)
    val floatingNavigationBar get() = sp.getBoolean(
        FLOATING_NAVIGATION_BAR,
        DEFAULT_FLOATING_NAVIGATION_BAR,
    )
    val actionButtonPosition get() = sp.getString(
        ACTION_BUTTON_POSITION,
        DEFAULT_ACTION_BUTTON_POSITION,
    )!!
    val homeIconCount get() = sp.getInt(HOME_ICON_COUNT, 5).coerceIn(3, 8)
    val fuzzySearch get() = sp.getBoolean(FUZZY_SEARCH, DEFAULT_FUZZY_SEARCH)
    val mipushEnhance get() = sp.getBoolean(MIPUSH_ENHANCE, DEFAULT_MIPUSH_ENHANCE)
    val onDemandUnfreeze get() = sp.getBoolean(ON_DEMAND_UNFREEZE, DEFAULT_ON_DEMAND_UNFREEZE)
    fun workingPermission(mode: String): String =
        WORKING_PERMISSION_VALUES.drop(1).firstOrNull { mode.startsWith(it) } ?: MODE_DEFAULT

    fun supportedWorkingActions(permission: String): List<String> = when (permission) {
        SHIZUKU, SU -> WORKING_ACTION_VALUES
        DHIZUKU, OWNER, ISLAND -> listOf(HIDE, SUSPEND)
        PRIVAPP -> listOf(STOP, DISABLE)
        else -> emptyList()
    }

    fun workingAction(mode: String): String {
        val actions = supportedWorkingActions(workingPermission(mode))
        return actions.firstOrNull { mode.endsWith(it) } ?: MODE_DEFAULT
    }

    fun combineWorkingMode(permission: String, preferredAction: String): String {
        val actions = supportedWorkingActions(permission)
        if (actions.isEmpty()) return MODE_DEFAULT
        val action = preferredAction.takeIf { it in actions } ?: actions.first()
        return permission + action
    }

    private val dir = "${app.filesDir.path}/v1"
    private val appsPath = "$dir/apps.json"
    private val tagsPath = "$dir/tags.json"
    private val tagWorkingActionsPath = "$dir/$KEY_TAG_WORKING_ACTIONS.json"

    val checkedList: MutableList<AppInfo> by lazy {
        mutableListOf<AppInfo>().apply {
            runCatching {
                val json = JSONArray(HFiles.read(appsPath))
                for (i in 0 until json.length()) {
                    add(with(json.getJSONObject(i)) {
                        AppInfo(
                            packageName = getString(KEY_PACKAGE),
                            pinned = optBoolean(KEY_PINNED),
                            whitelisted = optBoolean(KEY_WHITELISTED),
                            tagIdList = optJSONArray(KEY_TAGS)?.let {
                                MutableList(it.length()) { index -> it.getInt(index) }
                            } ?: mutableListOf(optInt(KEY_TAG))
                        )
                    })
                }
            }
        }
    }

    fun isChecked(packageName: String): Boolean = checkedList.any { it.packageName == packageName }

    fun addCheckedApp(packageName: String, tagId: Int = 0, saveApps: Boolean = true) {
        checkedList.add(AppInfo(packageName, tagIdList = mutableListOf(tagId)))
        if (saveApps) saveApps()
    }

    fun removeCheckedApp(packageName: String, saveApps: Boolean = true) {
        checkedList.removeAll { it.packageName == packageName }
        if (saveApps) saveApps()
    }

    fun saveApps() {
        if (!HFiles.exists(dir)) HFiles.createDirectories(dir)
        HFiles.write(appsPath, JSONArray().run {
            checkedList.forEach {
                put(
                    JSONObject()
                        .put(KEY_PACKAGE, it.packageName)
                        .put(KEY_PINNED, it.pinned)
                        .put(KEY_WHITELISTED, it.whitelisted)
                        .put(KEY_TAGS, JSONArray(it.tagIdList))
                )
            }
            toString()
        })
    }

    val tags: MutableList<Pair<String, Int>> by lazy {
        mutableListOf<Pair<String, Int>>().apply {
            runCatching {
                val json = JSONArray(HFiles.read(tagsPath))
                for (i in 0 until json.length()) {
                    add(with(json.getJSONObject(i)) { getString(KEY_TAG) to getInt(KEY_ID) })
                }
            }.onFailure {
                add(
                    runCatching { app.getString(R.string.label_default) }
                        .getOrDefault("Default") to 0,
                )
            }
        }
    }

    fun saveTags() {
        val activeTagIds = tags.mapTo(mutableSetOf()) { it.second.toString() }
        val disabledTagIds = sp.getStringSet(KEY_MIPUSH_DISABLED_TAGS, emptySet())
            .orEmpty()
            .intersect(activeTagIds)
        sp.edit { putStringSet(KEY_MIPUSH_DISABLED_TAGS, disabledTagIds) }
        if (!HFiles.exists(dir)) HFiles.createDirectories(dir)
        HFiles.write(tagsPath, JSONArray().run {
            tags.forEach {
                put(JSONObject().put(KEY_TAG, it.first).put(KEY_ID, it.second))
            }
            toString()
        })
    }

    private val tagWorkingActions: MutableMap<Int, String> by lazy {
        mutableMapOf<Int, String>().apply {
            runCatching {
                val content = HFiles.read(tagWorkingActionsPath) ?: return@runCatching
                val json = JSONObject(content)
                json.keys().forEach { tagId ->
                    val action = json.getString(tagId)
                    if (action in WORKING_ACTION_VALUES) put(tagId.toInt(), action)
                }
            }
        }
    }

    fun tagWorkingAction(tagId: Int): String? = tagWorkingActions[tagId]

    private fun tagMiPushEnabledForPackage(packageName: String): Boolean {
        val disabledTagIds = sp.getStringSet(KEY_MIPUSH_DISABLED_TAGS, emptySet())
            .orEmpty()
            .mapNotNull(String::toIntOrNull)
            .toSet()
        val activeTagIds = tags.mapTo(mutableSetOf()) { it.second }
        val appInfo = checkedList.firstOrNull { it.packageName == packageName } ?: return true
        return appInfo.tagIdList.none { it in disabledTagIds && it in activeTagIds }
    }

    // 供界面使用的局部设置不包含全局开关；实际投递策略另外合并全局状态。
    fun isMiPushEnabledForPackage(packageName: String): Boolean =
        tagMiPushEnabledForPackage(packageName)

    fun disabledMiPushPackagesSnapshot(): Set<String> = disabledMiPushPackagesSnapshot(sp.all)

    // 发布者传入同一次读取的偏好值，避免逐包读取时混入不同批次的标签设置。
    internal fun disabledMiPushPackagesSnapshot(settings: Map<String, *>): Set<String> {
        val disabledTagIds = (settings[KEY_MIPUSH_DISABLED_TAGS] as? Set<*>)
            .orEmpty()
            .mapNotNull { (it as? String)?.toIntOrNull() }
            .toSet()
        val activeTagIds = tags.toList().mapTo(mutableSetOf()) { it.second }
        return buildSet {
            checkedList.toList().forEach { appInfo ->
                if (appInfo.tagIdList.toList().any { it in disabledTagIds && it in activeTagIds }) {
                    add(appInfo.packageName)
                }
            }
        }
    }

    fun setTagMiPushEnabled(tagId: Int, enabled: Boolean) {
        val disabledTagIds = sp.getStringSet(KEY_MIPUSH_DISABLED_TAGS, emptySet())
            .orEmpty()
            .toMutableSet()
        if (enabled) disabledTagIds.remove(tagId.toString())
        else disabledTagIds.add(tagId.toString())
        sp.edit { putStringSet(KEY_MIPUSH_DISABLED_TAGS, disabledTagIds) }
    }

    fun isTagMiPushEnabled(tagId: Int): Boolean =
        tagId.toString() !in sp.getStringSet(KEY_MIPUSH_DISABLED_TAGS, emptySet()).orEmpty()

    fun replaceTagMiPushSetting(oldTagId: Int, newTagId: Int) {
        if (isTagMiPushEnabled(oldTagId)) return
        val disabledTagIds = sp.getStringSet(KEY_MIPUSH_DISABLED_TAGS, emptySet())
            .orEmpty()
            .toMutableSet()
        disabledTagIds.remove(oldTagId.toString())
        disabledTagIds.add(newTagId.toString())
        sp.edit { putStringSet(KEY_MIPUSH_DISABLED_TAGS, disabledTagIds) }
    }

    fun tagWorkingActionsSnapshot(): Map<Int, String> = tagWorkingActions.toMap()

    fun restoreTagWorkingActions(actions: Map<Int, String>) {
        tagWorkingActions.clear()
        actions.forEach { (tagId, action) ->
            if (action in WORKING_ACTION_VALUES) tagWorkingActions[tagId] = action
        }
        saveTagWorkingActions()
    }

    fun appOperationsSnapshot(): Set<Pair<String, String>> =
        sp.getStringSet(KEY_APP_OPERATIONS, emptySet())
            .orEmpty()
            .mapNotNull { value ->
                val separator = value.indexOf('\u0000')
                if (separator <= 0 || separator == value.lastIndex) {
                    null
                } else {
                    value.substring(0, separator) to value.substring(separator + 1)
                }
            }
            .toSet()

    fun hasAppOperation(packageName: String, workingMode: String): Boolean =
        "$workingMode\u0000$packageName" in
            sp.getStringSet(KEY_APP_OPERATIONS, emptySet()).orEmpty()

    fun recordAppOperations(packageNames: Collection<String>, workingMode: String, active: Boolean) {
        if (packageNames.isEmpty() || workingMode == MODE_DEFAULT) return
        val operations = sp.getStringSet(KEY_APP_OPERATIONS, emptySet()).orEmpty().toMutableSet()
        packageNames.forEach { packageName ->
            val operation = "$workingMode\u0000$packageName"
            if (active) operations.add(operation) else operations.remove(operation)
        }
        sp.edit { putStringSet(KEY_APP_OPERATIONS, operations) }
    }

    fun tagWorkingMode(tagId: Int): String {
        val permission = workingPermission(workingMode)
        val action = tagWorkingAction(tagId)
        return if (action != null && action in supportedWorkingActions(permission)) {
            permission + action
        } else workingMode
    }

    fun appWorkingModeTag(appInfo: AppInfo): Pair<Int?, String> {
        val permission = workingPermission(workingMode)
        val supportedActions = supportedWorkingActions(permission)
        val tagAndAction = tags.asSequence().mapNotNull { tag ->
            val action = tagWorkingAction(tag.second)
            if (tag.second in appInfo.tagIdList && action != null && action in supportedActions) {
                tag to action
            } else null
        }.firstOrNull()
        return tagAndAction?.let { (tag, action) ->
            tag.second to permission + action
        } ?: (null to workingMode)
    }

    fun setTagWorkingAction(tagId: Int, action: String?) {
        if (action != null && action in WORKING_ACTION_VALUES) tagWorkingActions[tagId] = action
        else tagWorkingActions.remove(tagId)
        saveTagWorkingActions()
    }

    fun replaceTagWorkingAction(oldTagId: Int, newTagId: Int, action: String?) {
        tagWorkingActions.remove(oldTagId)
        if (action != null && action in WORKING_ACTION_VALUES) tagWorkingActions[newTagId] = action
        saveTagWorkingActions()
    }

    private fun saveTagWorkingActions() {
        if (!HFiles.exists(dir)) HFiles.createDirectories(dir)
        HFiles.write(tagWorkingActionsPath, JSONObject().run {
            tagWorkingActions.forEach { (tagId, action) -> put(tagId.toString(), action) }
            toString()
        })
    }

    fun changeAppsSort(sort: String) = sp.edit { putString(SORT_BY, sort) }

    fun changeAppsFilter(filter: String, enabled: Boolean) = sp.edit { putBoolean(filter, enabled) }

}
