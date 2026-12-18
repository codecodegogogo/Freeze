package com.aistra.hail.xposed

import android.app.Application
import android.app.Notification
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import org.robolectric.RuntimeEnvironment
import de.robv.android.xposed.XC_MethodHook
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34], manifest = Config.NONE, application = Application::class,
    shadows = [
        MiPushToggleHookTest.CallbackShadow::class,
        MiPushToggleHookTest.MethodHookShadow::class,
        MiPushToggleHookTest.ParamShadow::class,
        MiPushToggleHookTest.MethodParamShadow::class,
        MiPushFreezeAfterNotificationTest.XposedBridgeShadow::class,
    ],
)
class MiPushDeliveryHookTest {
    @Test
    fun exactMiPushActionsRemainConfirmedWhenTheirRouteIsUnresolved() {
        val explicitTarget = Intent(MiPushDeliveryHook.ACTION_RECEIVE_MESSAGE)
            .setClassName("com.example.client", "com.example.client.PushReceiver")
            .setPackage("com.example.client")
        val route = MiPushDeliveryHook.classifyIntent(explicitTarget)
        assertTrue(route.confirmed)
        assertEquals("com.example.client", route.targetPackage)

        val packageOnly = Intent(MiPushDeliveryHook.ACTION_MESSAGE_ARRIVED)
            .setPackage("com.example.client")
        assertEquals("com.example.client", MiPushDeliveryHook.classifyIntent(packageOnly).targetPackage)

        val unknownTarget = MiPushDeliveryHook.classifyIntent(
            Intent(MiPushDeliveryHook.ACTION_RECEIVE_MESSAGE),
        )
        assertTrue(unknownTarget.confirmed)
        assertNull(unknownTarget.targetPackage)

        assertFalse(
            MiPushDeliveryHook.classifyIntent(
                Intent("com.xiaomi.mipush.RECEIVE_MESSAGE_EXTRA").setPackage("com.example.client"),
            ).confirmed,
        )
        val conflictingRoute = MiPushDeliveryHook.classifyIntent(
            Intent(MiPushDeliveryHook.ACTION_RECEIVE_MESSAGE)
                .setClassName("com.example.client", "com.example.client.PushReceiver")
                .setPackage("com.example.other"),
        )
        assertTrue(conflictingRoute.confirmed)
        assertNull(conflictingRoute.targetPackage)
        assertFalse(
            MiPushDeliveryHook.classifyIntent(
                Intent(MiPushDeliveryHook.ACTION_RECEIVE_MESSAGE)
                    .putExtra("target_package", "com.example.decoy"),
            ).targetPackage != null,
        )
    }

    @Test
    fun internalXmsfRouteResolvesClientFromTrustedPayloadForTagPolicy() {
        val intent = Intent(MiPushDeliveryHook.ACTION_RECEIVE_MESSAGE)
            .setClassName("com.xiaomi.xmsf", "com.xiaomi.xmsf.PushMessageHandler")
            .putExtras(
                Bundle().apply {
                    putByteArray(
                        "mipush_payload",
                        thriftContainer(
                            stringField(5, "com.example.unrelated"),
                            stringField(6, "com.example.tagged"),
                        ),
                    )
                },
            )
        val route = MiPushDeliveryHook.classifyIntent(intent)
        assertTrue(route.confirmed)
        assertEquals("com.example.tagged", route.targetPackage)

        val disabledTag = MiPushDeliveryPolicy.Snapshot(
            true,
            true,
            setOf("com.example.tagged"),
            5L,
        )
        assertTrue(MiPushDeliveryHook.shouldBlockBroadcast(disabledTag, intent))

        val enabledTag = MiPushDeliveryPolicy.Snapshot(true, true, emptySet(), 6L)
        assertFalse(MiPushDeliveryHook.shouldBlockBroadcast(enabledTag, intent))
    }

    @Test
    fun implicitRouteUsesOnlyThePackageNameInTheMiPushContainerPayload() {
        val intent = Intent(MiPushDeliveryHook.ACTION_RECEIVE_MESSAGE).putExtras(
            Bundle().apply {
                putByteArray(
                    "mipush_payload",
                    thriftContainer(
                        stringField(5, "com.example.unrelated"),
                        stringField(6, "com.example.tagged"),
                        stringField(7, "com.example.decoy"),
                    ),
                )
                putString("target_package", "com.example.untrusted")
            },
        )

        val route = MiPushDeliveryHook.classifyIntent(intent)
        assertTrue(route.confirmed)
        assertEquals("com.example.tagged", route.targetPackage)

        val policy = MiPushDeliveryPolicy.Snapshot(
            true,
            true,
            setOf("com.example.tagged"),
            3L,
        )
        assertTrue(MiPushDeliveryHook.shouldBlockBroadcast(policy, intent))
    }

    @Test
    fun ambiguousOrNonPayloadExtrasNeverBecomeTheTargetPackage() {
        val stringOnly = Intent(MiPushDeliveryHook.ACTION_RECEIVE_MESSAGE)
            .putExtra("target_package", "com.example.tagged")
        assertNull(MiPushDeliveryHook.classifyIntent(stringOnly).targetPackage)

        val ambiguous = Intent(MiPushDeliveryHook.ACTION_MESSAGE_ARRIVED).putExtras(
            Bundle().apply {
                putByteArray("mipush_payload", thriftContainer(stringField(6, "com.example.first")))
                putByteArray("push_payload", thriftContainer(stringField(6, "com.example.second")))
            },
        )
        assertNull(MiPushDeliveryHook.classifyIntent(ambiguous).targetPackage)
    }

    @Test
    fun explicitIntentRouteTakesPrecedenceOverPayloadPackage() {
        val intent = Intent(MiPushDeliveryHook.ACTION_RECEIVE_MESSAGE)
            .setPackage("com.example.routed")
            .putExtras(
                Bundle().apply {
                    putByteArray("mipush_payload", thriftContainer(stringField(6, "com.example.payload")))
                },
            )

        assertEquals("com.example.routed", MiPushDeliveryHook.classifyIntent(intent).targetPackage)
    }

    @Test
    fun selectorRouteCanResolveTheActualClientPackage() {
        val selector = Intent().setPackage("com.example.selectortarget")
        val intent = Intent(MiPushDeliveryHook.ACTION_RECEIVE_MESSAGE)
        intent.selector = selector

        val route = MiPushDeliveryHook.classifyIntent(intent)
        assertTrue(route.confirmed)
        assertEquals("com.example.selectortarget", route.targetPackage)
    }

    @Test
    fun disabledPackageIsBlockedAcrossBroadcastAndServiceGates() {
        val packageName = "com.example.tagged"
        val policy = MiPushDeliveryPolicy.Snapshot(true, true, setOf(packageName), 4L)
        val intent = Intent(MiPushDeliveryHook.ACTION_RECEIVE_MESSAGE)
            .setPackage(packageName)

        val broadcastParam = methodParam()
        assertTrue(
            MiPushDeliveryHook.applyBroadcastGate(
                broadcastParam, intent, null, 0, null, null, false, false, 0, policy,
            ),
        )
        assertEquals(0, broadcastParam.result)
        assertTrue(Shadow.extract<MiPushToggleHookTest.MethodParamShadow>(broadcastParam).returnEarly)

        val serviceParam = methodParam()
        assertTrue(MiPushDeliveryHook.applyStartServiceGate(serviceParam, intent, policy))
        assertNull(serviceParam.result)
        assertTrue(Shadow.extract<MiPushToggleHookTest.MethodParamShadow>(serviceParam).returnEarly)
    }

    @Test
    fun enabledTagKeepsBothOriginalDeliveryPathsAvailable() {
        val policy = MiPushDeliveryPolicy.Snapshot(true, true, emptySet(), 4L)
        val intent = Intent(MiPushDeliveryHook.ACTION_RECEIVE_MESSAGE)
            .setPackage("com.example.allowed")
        val broadcastParam = methodParam()
        assertFalse(
            MiPushDeliveryHook.applyBroadcastGate(
                broadcastParam, intent, null, 0, null, null, false, false, 0, policy,
            ),
        )
        assertFalse(Shadow.extract<MiPushToggleHookTest.MethodParamShadow>(broadcastParam).returnEarly)

        val serviceParam = methodParam()
        assertFalse(MiPushDeliveryHook.applyStartServiceGate(serviceParam, intent, policy))
        assertFalse(Shadow.extract<MiPushToggleHookTest.MethodParamShadow>(serviceParam).returnEarly)
    }

    @Test
    fun onlyVerifiedProxySignaturesAreHookable() {
        val broadcast = arrayOf(
            "android.app.IApplicationThread",
            Intent::class.java.name,
            String::class.java.name,
            "android.content.IIntentReceiver",
            "int",
            String::class.java.name,
            Bundle::class.java.name,
            arrayOf<String>().javaClass.name,
            "int",
            Bundle::class.java.name,
            "boolean",
            "boolean",
            "int",
        )
        assertTrue(
            MiPushDeliveryHook.isSupportedSignatureForTest(
                "broadcastIntent", "int", *broadcast,
            ),
        )
        assertTrue(
            MiPushDeliveryHook.isSupportedSignatureForTest(
                "broadcastIntentWithFeature",
                "int",
                "android.app.IApplicationThread",
                String::class.java.name,
                Intent::class.java.name,
                String::class.java.name,
                "android.content.IIntentReceiver",
                "int",
                String::class.java.name,
                Bundle::class.java.name,
                arrayOf<String>().javaClass.name,
                "int",
                Bundle::class.java.name,
                "boolean",
                "boolean",
                "int",
            ),
        )
        assertTrue(
            MiPushDeliveryHook.isSupportedSignatureForTest(
                "startService",
                ComponentName::class.java.name,
                "android.app.IApplicationThread",
                Intent::class.java.name,
                String::class.java.name,
                "boolean",
                String::class.java.name,
                String::class.java.name,
                "int",
            ),
        )
        assertFalse(
            MiPushDeliveryHook.isSupportedSignatureForTest(
                "broadcastIntent", "java.lang.Object", *broadcast,
            ),
        )
    }

    @Test
    @Config(sdk = [34, 35])
    fun realFrameworkBroadcastSignatureAppliesTagPolicyAndCompletesTheCorrectCallback() {
        val method = Class.forName("android.app.IActivityManager\$Stub\$Proxy")
            .declaredMethods.single { it.name == "broadcastIntentWithFeature" }
        assertEquals(16, method.parameterCount)
        assertTrue(
            MiPushDeliveryHook.isSupportedSignatureForTest(
                method.name, method.returnType.name, *method.parameterTypes.map { it.name }.toTypedArray(),
            ),
        )
        val target = "com.example.tagged"
        val intent = Intent(MiPushDeliveryHook.ACTION_RECEIVE_MESSAGE)
            .setClassName("com.xiaomi.xmsf", "com.xiaomi.xmsf.PushMessageHandler")
            .putExtra("mipush_payload", thriftContainer(stringField(6, target)))
        val received = mutableListOf<Array<out Any?>>()
        val receiverInterface = Class.forName("android.content.IIntentReceiver")
        val receiver = Proxy.newProxyInstance(
            receiverInterface.classLoader, arrayOf(receiverInterface),
        ) { _, callback, args ->
            if (callback.name == "performReceive") received += args!!
            null
        }
        val resultExtras = Bundle().apply { putString("test_result", "retained") }
        fun newParam() = methodParam().apply {
            this.method = method
            args = arrayOf(
                null, "feature", intent, null, receiver, 42, "result", resultExtras,
                arrayOf("example.required"), arrayOf("example.excluded"),
                arrayOf("com.example.excluded"), 0, Bundle(), true, false, 7,
            )
        }
        val hook = MiPushDeliveryHook::class.java.getDeclaredConstructor()
            .apply { isAccessible = true }.newInstance()
        val before = MiPushDeliveryHook::class.java.getDeclaredMethod(
            "beforeHookedMethod", XC_MethodHook.MethodHookParam::class.java,
        ).apply { isAccessible = true }

        try {
            MiPushPreferences.resetForTests()
            MiPushPreferences.applyAuthoritativeSnapshotForTest(
                MiPushDeliveryPolicy.Snapshot(true, true, setOf(target), 1L),
            )
            val blocked = newParam()
            before.invoke(hook, blocked)
            assertEquals(0, blocked.result)
            assertTrue(Shadow.extract<MiPushToggleHookTest.MethodParamShadow>(blocked).returnEarly)
            assertEquals(1, received.size)
            assertEquals(listOf(intent, 42, "result", resultExtras, true, false, 7), received.single().toList())

            MiPushPreferences.applyAuthoritativeSnapshotForTest(
                MiPushDeliveryPolicy.Snapshot(true, true, emptySet(), 2L),
            )
            val allowed = newParam()
            before.invoke(hook, allowed)
            assertFalse(Shadow.extract<MiPushToggleHookTest.MethodParamShadow>(allowed).returnEarly)
            assertEquals(1, received.size)
        } finally {
            MiPushPreferences.resetForTests()
        }
    }

    @Test
    fun blockedBroadcastStaysBlockedWhenUnsafeCallbackCannotBeCompleted() {
        val policy = MiPushDeliveryPolicy.Snapshot(true, false, emptySet(), 1L)
        val intent = Intent(MiPushDeliveryHook.ACTION_RECEIVE_MESSAGE)
        val param = methodParam()
        var originalCalls = 0

        val blocked = MiPushDeliveryHook.applyBroadcastGate(
            param,
            intent,
            null,
            0,
            null,
            null,
            true,
            false,
            0,
            policy,
        )
        if (!blocked) originalCalls++
        assertTrue(blocked)
        assertEquals(0, originalCalls)
        assertEquals(0, param.result)

        val unsafeCallbackParam = methodParam()
        val blockedWithUnsafeCallback = MiPushDeliveryHook.applyBroadcastGate(
            unsafeCallbackParam,
            intent,
            Any(),
            0,
            null,
            null,
            true,
            false,
            0,
            policy,
        )
        if (!blockedWithUnsafeCallback) originalCalls++
        assertTrue(blockedWithUnsafeCallback)
        assertEquals(0, originalCalls)
        assertEquals(0, unsafeCallbackParam.result)
        assertTrue(Shadow.extract<MiPushToggleHookTest.MethodParamShadow>(unsafeCallbackParam).returnEarly)
    }

    @Test
    @Config(sdk = [34, 35])
    fun realFrameworkNotificationProxyAppliesGlobalAndPerTagPolicy() {
        val method = Class.forName("android.app.INotificationManager\$Stub\$Proxy")
            .declaredMethods.single { it.name == "enqueueNotificationWithTag" }
        assertTrue(
            MiPushDeliveryHook.isSupportedSignatureForTest(
                method.name, method.returnType.name, *method.parameterTypes.map { it.name }.toTypedArray(),
            ),
        )
        val app = RuntimeEnvironment.getApplication()
        val blockedTarget = "com.ss.android.ugc.aweme"
        val allowedTarget = "com.example.allowed"
        val blockedNotification = Notification.Builder(app, "mipush|$blockedTarget|100681").build()
        val allowedNotification = Notification.Builder(app, "mipush|$allowedTarget|100001").build()
        val xmsfSelfNotification = Notification.Builder(app, "xmsf_foreground").build()

        fun newParam(pkg: String, opPkg: String, notification: Notification) = methodParam().apply {
            this.method = method
            args = arrayOf(pkg, opPkg, null, 2037618767, notification, 0)
        }

        val hook = MiPushDeliveryHook::class.java.getDeclaredConstructor()
            .apply { isAccessible = true }.newInstance()
        val before = MiPushDeliveryHook::class.java.getDeclaredMethod(
            "beforeHookedMethod", XC_MethodHook.MethodHookParam::class.java,
        ).apply { isAccessible = true }

        try {
            MiPushPreferences.resetForTests()
            MiPushPreferences.applyAuthoritativeSnapshotForTest(
                MiPushDeliveryPolicy.Snapshot(true, true, setOf(blockedTarget), 1L),
            )

            // Disabled tag under global ON -> blocked
            val blockedParam = newParam(blockedTarget, "com.xiaomi.xmsf", blockedNotification)
            before.invoke(hook, blockedParam)
            assertTrue(Shadow.extract<MiPushToggleHookTest.MethodParamShadow>(blockedParam).returnEarly)
            assertNull(blockedParam.result)

            // Enabled tag under global ON -> allowed
            val allowedParam = newParam(allowedTarget, "com.xiaomi.xmsf", allowedNotification)
            before.invoke(hook, allowedParam)
            assertFalse(Shadow.extract<MiPushToggleHookTest.MethodParamShadow>(allowedParam).returnEarly)

            // XMSF's own non-MiPush internal notification -> never blocked
            val xmsfSelfParam = newParam("com.xiaomi.xmsf", "com.xiaomi.xmsf", xmsfSelfNotification)
            before.invoke(hook, xmsfSelfParam)
            assertFalse(Shadow.extract<MiPushToggleHookTest.MethodParamShadow>(xmsfSelfParam).returnEarly)

            // Global OFF -> even enabled-tag app is blocked
            MiPushPreferences.applyAuthoritativeSnapshotForTest(
                MiPushDeliveryPolicy.Snapshot(true, false, emptySet(), 2L),
            )
            val globalOffParam = newParam(allowedTarget, "com.xiaomi.xmsf", allowedNotification)
            before.invoke(hook, globalOffParam)
            assertTrue(Shadow.extract<MiPushToggleHookTest.MethodParamShadow>(globalOffParam).returnEarly)
        } finally {
            MiPushPreferences.resetForTests()
        }
    }

    @Test
    fun systemServerNotificationGateRespectsPerTagPolicyAndNeverBlocksRegularAppNotifications() {
        val app = RuntimeEnvironment.getApplication()
        val blockedTarget = "com.ss.android.ugc.aweme"
        val allowedTarget = "com.example.allowed"
        val mipushNotifBlocked = Notification.Builder(app, "mipush|$blockedTarget|100681").build()
        val mipushNotifAllowed = Notification.Builder(app, "mipush|$allowedTarget|100001").build()
        val normalNotif = Notification.Builder(app, "chat_messages").build()

        val tagBlockedPolicy = MiPushDeliveryPolicy.Snapshot(true, true, setOf(blockedTarget), 1L)
        val globalOffPolicy = MiPushDeliveryPolicy.Snapshot(true, false, emptySet(), 2L)

        // HyperOS/MIUI case where callingUid/opPkg were rewritten to target app, only mipush| channel remains
        assertTrue(
            MiPushNotificationHook.shouldBlockSystemServerNotification(
                blockedTarget, blockedTarget, false, mipushNotifBlocked, tagBlockedPolicy,
            ),
        )
        // Explicit XMSF caller even on custom channel -> blocked for disabled tag
        assertTrue(
            MiPushNotificationHook.shouldBlockSystemServerNotification(
                blockedTarget, "com.xiaomi.xmsf", true, normalNotif, tagBlockedPolicy,
            ),
        )
        // Enabled tag -> allowed when global ON
        assertFalse(
            MiPushNotificationHook.shouldBlockSystemServerNotification(
                allowedTarget, "com.xiaomi.xmsf", true, mipushNotifAllowed, tagBlockedPolicy,
            ),
        )
        // Global OFF -> blocks even enabled-tag MiPush notifications
        assertTrue(
            MiPushNotificationHook.shouldBlockSystemServerNotification(
                allowedTarget, allowedTarget, false, mipushNotifAllowed, globalOffPolicy,
            ),
        )
        // Regular app's own non-MiPush notification -> NEVER blocked even if tag disabled or global OFF
        assertFalse(
            MiPushNotificationHook.shouldBlockSystemServerNotification(
                blockedTarget, blockedTarget, false, normalNotif, tagBlockedPolicy,
            ),
        )
        assertFalse(
            MiPushNotificationHook.shouldBlockSystemServerNotification(
                blockedTarget, blockedTarget, false, normalNotif, globalOffPolicy,
            ),
        )
    }

    @Test
    fun arePackageRulesEnabledRequiresAllClientPackagesAndIgnoresInternalPackages() {
        try {
            MiPushPreferences.resetForTests()
            // Cold start fail-closed
            assertFalse(MiPushNotificationHook.arePackageRulesEnabledStatic(setOf("com.example.allowed")))

            MiPushPreferences.applyAuthoritativeSnapshotForTest(
                MiPushDeliveryPolicy.Snapshot(true, true, setOf("com.ss.android.ugc.aweme"), 1L),
            )
            assertFalse(MiPushNotificationHook.arePackageRulesEnabledStatic(emptySet()))
            assertFalse(MiPushNotificationHook.arePackageRulesEnabledStatic(setOf("android", "com.xiaomi.xmsf")))
            // Mixed internal + disabled client package must return false (previously returned true via OR)
            assertFalse(
                MiPushNotificationHook.arePackageRulesEnabledStatic(
                    setOf("com.xiaomi.xmsf", "com.ss.android.ugc.aweme"),
                ),
            )
            assertFalse(
                MiPushNotificationHook.arePackageRulesEnabledStatic(
                    setOf("com.example.allowed", "com.ss.android.ugc.aweme"),
                ),
            )
            assertTrue(
                MiPushNotificationHook.arePackageRulesEnabledStatic(
                    setOf("com.xiaomi.xmsf", "com.example.allowed"),
                ),
            )

            // Global OFF -> returns false even for enabled client package
            MiPushPreferences.applyAuthoritativeSnapshotForTest(
                MiPushDeliveryPolicy.Snapshot(true, false, emptySet(), 2L),
            )
            assertFalse(MiPushNotificationHook.arePackageRulesEnabledStatic(setOf("com.example.allowed")))
        } finally {
            MiPushPreferences.resetForTests()
        }
    }

    private fun thriftContainer(vararg fields: ByteArray): ByteArray =
        ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { output ->
                fields.forEach { output.write(it) }
                output.writeByte(0)
            }
        }.toByteArray()

    private fun stringField(id: Int, value: String): ByteArray =
        ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { output ->
                val content = value.toByteArray(Charsets.UTF_8)
                output.writeByte(11)
                output.writeShort(id)
                output.writeInt(content.size)
                output.write(content)
            }
        }.toByteArray()

    private fun methodParam(): XC_MethodHook.MethodHookParam =
        XC_MethodHook.MethodHookParam::class.java.getDeclaredConstructor()
            .apply { isAccessible = true }
            .newInstance()
}
