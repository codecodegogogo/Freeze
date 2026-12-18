package com.aistra.hail.xposed

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, application = Application::class)
class MiPushPreferencesSnapshotTest {
    @Before
    fun resetPolicyCache() {
        MiPushPreferences.resetForTests()
    }

    @Test
    fun coldStartBlocksConfirmedMessagesUntilAnAuthoritativePolicyIsLoaded() {
        val snapshot = MiPushPreferences.deliverySnapshot()

        assertFalse(snapshot.initialized)
        assertFalse(MiPushPreferences.isEnabled())
        assertFalse(MiPushPreferences.isEnabledForPackage("com.example.client"))
        assertTrue(MiPushDeliveryPolicy.shouldBlock(snapshot, true, "com.example.client"))
        assertFalse(MiPushDeliveryPolicy.shouldBlock(snapshot, false, "com.example.client"))
    }

    @Test
    fun xmsfProcessRejectsAndroidSystemContextAndLoadsOnceRealXmsfContextArrives() {
        val provider = ResponseProvider(
            listOf(
                policyBundle(
                    enabled = true,
                    disabled = listOf("com.ss.android.ugc.aweme"),
                    revision = 3L,
                ),
            ),
        )
        register(provider)
        MiPushPreferences.setProcessName("com.xiaomi.xmsf")

        val baseApp = RuntimeEnvironment.getApplication()
        val fakeSystemContext = object : ContextWrapper(baseApp) {
            override fun getPackageName(): String = "android"
            override fun getApplicationContext(): Context = this
        }
        MiPushPreferences.setClientContext(fakeSystemContext)
        // System context ("android") must be rejected in XMSF, so provider is NOT called yet
        assertFalse(provider.completed.await(150, TimeUnit.MILLISECONDS))
        assertFalse(MiPushPreferences.deliverySnapshot().initialized)

        val realXmsfContext = object : ContextWrapper(baseApp) {
            override fun getPackageName(): String = "com.xiaomi.xmsf"
            override fun getApplicationContext(): Context = this
        }
        MiPushPreferences.setClientContext(realXmsfContext)
        assertTrue(provider.completed.await(2, TimeUnit.SECONDS))
        awaitPolicyRevision(3L)

        assertTrue(MiPushPreferences.isEnabled())
        assertFalse(MiPushPreferences.isEnabledForPackage("com.ss.android.ugc.aweme"))
        assertTrue(MiPushPreferences.isEnabledForPackage("com.example.allowed"))
    }

    @Test
    fun incompleteProviderBundleDoesNotReplaceTheCachedPolicy() {
        val provider = ResponseProvider(listOf(Bundle().apply {
            putBoolean(MiPushPreferences.KEY_ENABLED, false)
            putLong(MiPushPreferences.KEY_POLICY_REVISION, 6L)
        }))
        register(provider)
        MiPushPreferences.applyAuthoritativeSnapshotForTest(
            MiPushDeliveryPolicy.Snapshot(true, true, setOf("com.example.keep"), 5L),
        )

        MiPushPreferences.setClientContext(RuntimeEnvironment.getApplication())
        assertTrue(provider.completed.await(2, TimeUnit.SECONDS))
        Thread.sleep(50L)

        val current = MiPushPreferences.deliverySnapshot()
        assertTrue(current.enabled)
        assertEquals(5L, current.revision)
        assertTrue(current.disabledPackages.contains("com.example.keep"))
    }

    @Test
    fun staleRefreshCannotOverwriteANewerSignalAndAProviderRestartCanResetRevision() {
        val provider = SequencedProvider(
            policyBundle(enabled = true, disabled = listOf("com.example.stale"), revision = 9L),
            policyBundle(enabled = false, disabled = emptyList(), revision = 1L),
        )
        register(provider)
        MiPushPreferences.applyAuthoritativeSnapshotForTest(
            MiPushDeliveryPolicy.Snapshot(true, true, setOf("com.example.current"), 8L),
        )

        MiPushPreferences.setClientContext(RuntimeEnvironment.getApplication())
        assertTrue(provider.firstStarted.await(2, TimeUnit.SECONDS))
        MiPushPreferences.updateFromBroadcast(
            android.content.Intent(MiPushPreferences.ACTION_SETTINGS_CHANGED)
                .putExtra(MiPushPreferences.KEY_ENABLED, true),
        )
        provider.releaseFirst.countDown()

        assertTrue(provider.secondStarted.await(2, TimeUnit.SECONDS))
        awaitPolicyRevision(1L)
        val current = MiPushPreferences.deliverySnapshot()
        assertFalse(current.enabled)
        assertEquals(1L, current.revision)
        assertFalse(current.disabledPackages.contains("com.example.stale"))
    }

    private fun register(provider: ContentProvider) {
        ShadowContentResolver.registerProviderInternal(MiPushPreferences.PROVIDER_AUTHORITY, provider)
    }

    private fun awaitPolicyRevision(revision: Long) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2L)
        while (System.nanoTime() < deadline) {
            if (MiPushPreferences.deliverySnapshot().revision == revision) return
            Thread.sleep(10L)
        }
        assertEquals(revision, MiPushPreferences.deliverySnapshot().revision)
    }

    private fun policyBundle(enabled: Boolean, disabled: List<String>, revision: Long) =
        Bundle().apply {
            putBoolean(MiPushPreferences.KEY_ENABLED, enabled)
            putStringArrayList(MiPushPreferences.KEY_DISABLED_PACKAGES, ArrayList(disabled))
            putLong(MiPushPreferences.KEY_POLICY_REVISION, revision)
        }

    private open class ResponseProvider(private val responses: List<Bundle>) : ContentProvider() {
        val completed = CountDownLatch(1)
        private val calls = AtomicInteger()

        override fun onCreate() = true

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
            val index = calls.getAndIncrement()
            try {
                return responses[index.coerceAtMost(responses.lastIndex)]
            } finally {
                completed.countDown()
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

    private class SequencedProvider(first: Bundle, second: Bundle) : ResponseProvider(listOf(first, second)) {
        val firstStarted = CountDownLatch(1)
        val secondStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        private val callIndex = AtomicInteger()

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
            return when (callIndex.getAndIncrement()) {
                0 -> {
                    firstStarted.countDown()
                    releaseFirst.await(2, TimeUnit.SECONDS)
                    super.call(method, arg, extras)
                }
                else -> {
                    secondStarted.countDown()
                    super.call(method, arg, extras)
                }
            }
        }
    }
}
