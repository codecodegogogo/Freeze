package com.aistra.hail.xposed

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MiPushDeliveryPolicyTest {
    @Test
    fun unknownGlobalStateBlocksOnlyConfirmedNewMiPushDeliveries() {
        val unknown = MiPushDeliveryPolicy.Snapshot(false, true, emptySet(), 0L)

        assertTrue(MiPushDeliveryPolicy.shouldBlock(unknown, true, "com.example.client"))
        assertFalse(MiPushDeliveryPolicy.shouldBlock(unknown, false, "com.example.client"))
        assertFalse(MiPushDeliveryPolicy.shouldBlock(null, false, null))
    }

    @Test
    fun globalOffBlocksConfirmedDeliveriesAndGlobalOnUsesPackageRules() {
        val globallyDisabled = MiPushDeliveryPolicy.Snapshot(true, false, emptySet(), 4L)
        val packageDisabled = MiPushDeliveryPolicy.Snapshot(
            true,
            true,
            setOf("com.example.blocked"),
            5L,
        )

        assertTrue(MiPushDeliveryPolicy.shouldBlock(globallyDisabled, true, "com.example.client"))
        assertTrue(MiPushDeliveryPolicy.shouldBlock(globallyDisabled, true, null))
        assertFalse(MiPushDeliveryPolicy.shouldBlock(globallyDisabled, false, "com.example.client"))
        assertTrue(MiPushDeliveryPolicy.shouldBlock(packageDisabled, true, "com.example.blocked"))
        assertFalse(MiPushDeliveryPolicy.shouldBlock(packageDisabled, true, "com.example.allowed"))
        assertFalse(MiPushDeliveryPolicy.shouldBlock(packageDisabled, true, null))
        assertFalse(MiPushDeliveryPolicy.shouldBlock(packageDisabled, true, ""))
    }

    @Test
    fun snapshotDefensivelyCopiesAndExposesAnImmutablePackageSet() {
        val source = mutableSetOf("com.example.blocked")
        val snapshot = MiPushDeliveryPolicy.Snapshot(true, true, source, 1L)
        source.add("com.example.later")

        assertTrue(snapshot.disabledPackages.contains("com.example.blocked"))
        assertFalse(snapshot.disabledPackages.contains("com.example.later"))
        try {
            snapshot.disabledPackages.add("com.example.mutation")
            throw AssertionError("snapshot package set must be immutable")
        } catch (_: UnsupportedOperationException) {
            // Expected.
        }
    }
}
