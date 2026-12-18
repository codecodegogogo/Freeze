package com.aistra.hail.xposed

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.callbacks.XCallback
import java.lang.reflect.Modifier
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34], manifest = Config.NONE, application = Application::class,
    shadows = [
        MiPushToggleHookTest.CallbackShadow::class,
        MiPushToggleHookTest.MethodHookShadow::class,
        MiPushToggleHookTest.ParamShadow::class,
        MiPushToggleHookTest.MethodParamShadow::class,
    ],
)
class MiPushToggleHookTest {
    @Before
    fun resetPolicyCache() {
        MiPushPreferences.resetForTests()
    }

    @Test
    fun broadcastIsOnlyARefreshSignalAndCannotApplyItsPayload() {
        MiPushPreferences.applyAuthoritativeSnapshotForTest(
            MiPushDeliveryPolicy.Snapshot(
                true,
                true,
                setOf("com.example.blocked"),
                2L,
            ),
        )

        MiPushPreferences.updateFromBroadcast(
            Intent(MiPushPreferences.ACTION_SETTINGS_CHANGED)
                .putExtra(MiPushPreferences.KEY_ENABLED, false)
                .putExtra(MiPushPreferences.KEY_DISABLED_PACKAGES, arrayOf("com.example.allowed")),
        )

        assertTrue(MiPushPreferences.isEnabled())
        assertTrue(MiPushPreferences.isPackageDisabled("com.example.blocked"))
        assertFalse(MiPushPreferences.isPackageDisabled("com.example.allowed"))
    }

    @Test
    fun unrelatedBroadcastDoesNotChangeTheSwitch() {
        MiPushPreferences.applyAuthoritativeSnapshotForTest(
            MiPushDeliveryPolicy.Snapshot(true, true, emptySet(), 1L),
        )
        MiPushPreferences.updateFromBroadcast(Intent("com.example.UNRELATED"))
        assertTrue(MiPushPreferences.isEnabled())
    }

    @Test
    fun olderProviderRevisionCannotReplaceCurrentPolicyWithinOneSourceGeneration() {
        MiPushPreferences.applyAuthoritativeSnapshotForTest(
            MiPushDeliveryPolicy.Snapshot(
                true,
                true,
                setOf("com.example.blocked"),
                7L,
            ),
        )

        assertFalse(
            MiPushPreferences.applyProviderSnapshotForTest(
                MiPushDeliveryPolicy.Snapshot(true, false, emptySet(), 6L),
            ),
        )
        assertEquals(7L, MiPushPreferences.deliverySnapshot().revision)
        assertTrue(MiPushPreferences.isPackageDisabled("com.example.blocked"))
    }

    @Test
    fun authoritativeRefreshCanAcceptLowerRevisionAfterSourceRestartSignal() {
        MiPushPreferences.applyAuthoritativeSnapshotForTest(
            MiPushDeliveryPolicy.Snapshot(true, true, setOf("com.example.blocked"), 7L),
        )
        MiPushPreferences.updateFromBroadcast(Intent(MiPushPreferences.ACTION_SETTINGS_CHANGED))

        assertTrue(
            MiPushPreferences.applyProviderSnapshotForTest(
                MiPushDeliveryPolicy.Snapshot(true, true, emptySet(), 1L),
            ),
        )
        assertEquals(1L, MiPushPreferences.deliverySnapshot().revision)
        assertFalse(MiPushPreferences.isPackageDisabled("com.example.blocked"))
    }

    @Test
    fun incompleteProviderBundleDoesNotReplaceCachedPolicy() {
        val provider = ResponseProvider(
            Bundle().apply {
                putBoolean(MiPushPreferences.KEY_ENABLED, false)
                putLong(MiPushPreferences.KEY_POLICY_REVISION, 9L)
            },
        )
        ShadowContentResolver.registerProviderInternal(
            MiPushPreferences.PROVIDER_AUTHORITY,
            provider,
        )
        MiPushPreferences.applyAuthoritativeSnapshotForTest(
            MiPushDeliveryPolicy.Snapshot(true, true, setOf("com.example.blocked"), 8L),
        )

        MiPushPreferences.setClientContext(RuntimeEnvironment.getApplication())
        assertTrue(provider.finished.await(2, TimeUnit.SECONDS))
        awaitRefreshCompletion()

        val current = MiPushPreferences.deliverySnapshot()
        assertTrue(current.enabled)
        assertEquals(8L, current.revision)
        assertTrue(current.disabledPackages.contains("com.example.blocked"))
    }

    @Test
    fun coldStartBlocksConfirmedMiPushUntilPolicyIsLoaded() {
        val initial = MiPushPreferences.deliverySnapshot()

        assertFalse(initial.initialized)
        assertTrue(
            MiPushDeliveryPolicy.shouldBlock(
                initial,
                true,
                "com.example.client",
            ),
        )
        assertFalse(
            MiPushDeliveryPolicy.shouldBlock(
                initial,
                false,
                "com.example.client",
            ),
        )
    }

    @Test
    fun preferenceStateDoesNotUseAClassMonitor() {
        assertFalse(
            Modifier.isSynchronized(
                MiPushPreferences::class.java
                    .getDeclaredMethod("isEnabled")
                    .modifiers,
            ),
        )
        assertFalse(
            Modifier.isSynchronized(
                MiPushPreferences::class.java
                    .getDeclaredMethod("updateFromBroadcast", Intent::class.java)
                    .modifiers,
            ),
        )
    }

    @Test
    fun blockedProviderQueryDoesNotBlockTheHookThread() {
        val provider = BlockingProvider()
        ShadowContentResolver.registerProviderInternal(
            MiPushPreferences.PROVIDER_AUTHORITY,
            provider,
        )
        MiPushPreferences.applyAuthoritativeSnapshotForTest(
            MiPushDeliveryPolicy.Snapshot(true, true, emptySet(), 1L),
        )

        try {
            MiPushPreferences.setClientContext(RuntimeEnvironment.getApplication())
            assertTrue(provider.started.await(2, TimeUnit.SECONDS))

            val startedAt = System.nanoTime()
            val enabled = MiPushPreferences.isEnabled()
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

            assertTrue(enabled)
            assertTrue("isEnabled blocked for ${elapsedMs}ms", elapsedMs < 500)
        } finally {
            provider.release.countDown()
            provider.finished.await(2, TimeUnit.SECONDS)
        }
    }

    @Test
    fun enabledSwitchRunsBothOriginalCallbacks() {
        val hook = CountingHook(true)
        val param = param()
        hook.before(param)
        hook.after(param)
        assertEquals(1, hook.beforeCalls)
        assertEquals(1, hook.afterCalls)
    }

    @Test
    fun enablingAfterBeforePhaseDoesNotRunAnUnpairedAfterCallback() {
        val hook = CountingHook(false)
        val param = param()
        hook.before(param)
        hook.enabled = true
        hook.after(param)
        assertEquals(0, hook.beforeCalls)
        assertEquals(0, hook.afterCalls)
    }

    @Test
    fun disablingDuringTheCallStillLetsTheOriginalAfterCallbackCleanUp() {
        val hook = CountingHook(true)
        val param = param()
        hook.before(param)
        hook.enabled = false
        hook.after(param)
        assertEquals(1, hook.afterCalls)
    }

    @Test
    fun callbacksOnTheSameMethodDoNotOverwriteEachOthersSwitchState() {
        val enabled = CountingHook(true)
        val disabled = CountingHook(false)
        val param = param()
        enabled.before(param)
        disabled.before(param)
        disabled.after(param)
        enabled.after(param)
        assertEquals(1, enabled.afterCalls)
        assertEquals(0, disabled.afterCalls)
    }

    private fun awaitRefreshCompletion() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        while (MiPushPreferences.isRefreshInFlightForTest() && System.nanoTime() < deadline) {
            Thread.sleep(5)
        }
        assertFalse("provider refresh did not finish", MiPushPreferences.isRefreshInFlightForTest())
    }

    private fun param(): XC_MethodHook.MethodHookParam =
        XC_MethodHook.MethodHookParam::class.java.getDeclaredConstructor().apply { isAccessible = true }
            .newInstance()

    private class CountingHook(var enabled: Boolean) : MiPushToggleHook() {
        var beforeCalls = 0
        var afterCalls = 0
        override fun isEnabled() = enabled
        override fun beforeEnabled(param: MethodHookParam) { beforeCalls++ }
        override fun afterEnabled(param: MethodHookParam) { afterCalls++ }
        fun before(param: MethodHookParam) = beforeHookedMethod(param)
        fun after(param: MethodHookParam) = afterHookedMethod(param)
    }

    private class ResponseProvider(private val response: Bundle) : ContentProvider() {
        val finished = CountDownLatch(1)

        override fun onCreate() = true

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? = try {
            Bundle(response)
        } finally {
            finished.countDown()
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

    private class BlockingProvider : ContentProvider() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)

        override fun onCreate() = true

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
            started.countDown()
            try {
                release.await(2, TimeUnit.SECONDS)
                return Bundle().apply {
                    putBoolean(MiPushPreferences.KEY_ENABLED, false)
                    putStringArrayList(MiPushPreferences.KEY_DISABLED_PACKAGES, arrayListOf())
                    putLong(MiPushPreferences.KEY_POLICY_REVISION, 2L)
                }
            } finally {
                finished.countDown()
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

    // Supply the SDK stubs' constructors, extras and result storage, not ART hooking behavior.
    @Implements(value = XCallback::class, isInAndroidSdk = false)
    open class CallbackShadow {
        @Implementation open fun __constructor__() {}
    }

    @Implements(value = XC_MethodHook::class, isInAndroidSdk = false)
    class MethodHookShadow : CallbackShadow() {
        @Implementation override fun __constructor__() {}
    }

    @Implements(value = XCallback.Param::class, isInAndroidSdk = false)
    open class ParamShadow {
        private val extras = mutableMapOf<String, Any?>()
        @Implementation open fun __constructor__() {}
        @Implementation fun getObjectExtra(key: String): Any? = extras[key]
        @Implementation fun setObjectExtra(key: String, value: Any?) { extras[key] = value }
    }

    @Implements(value = XC_MethodHook.MethodHookParam::class, isInAndroidSdk = false)
    class MethodParamShadow : ParamShadow() {
        private var hookResult: Any? = null
        var returnEarly = false
            private set

        @Implementation override fun __constructor__() {}
        @Implementation fun getResult(): Any? = hookResult
        @Implementation fun setResult(value: Any?) {
            hookResult = value
            returnEarly = true
        }
    }
}
