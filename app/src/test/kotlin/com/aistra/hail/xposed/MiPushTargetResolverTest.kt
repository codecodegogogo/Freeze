package com.aistra.hail.xposed

import android.content.Intent
import android.os.Bundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MiPushTargetResolverTest {
    @Test
    fun extractsOnlyTheThriftPackageNameField() {
        val payload = thriftContainer(
            stringField(5, "com.example.unrelated"),
            stringField(6, "com.example.target"),
            stringField(7, "com.example.decoy"),
        )

        assertEquals("com.example.target", readPackageName(payload))
    }

    @Test
    fun rejectsMissingMalformedAndConflictingPackageFields() {
        assertNull(readPackageName(thriftContainer(stringField(5, "com.example.other"))))
        assertNull(readPackageName(byteArrayOf(11, 0)))
        assertNull(
            readPackageName(
                thriftContainer(
                    stringField(6, "com.example.first"),
                    stringField(6, "com.example.second"),
                ),
            ),
        )
    }

    @Test
    fun findsUniqueThriftTargetInAlternateByteArrayExtraOrNestedIntent() {
        val payload = thriftContainer(stringField(6, "com.example.target"))
        val alternateKey = Intent(MiPushDeliveryHook.ACTION_RECEIVE_MESSAGE)
            .putExtra("key_message", payload)
        assertEquals("com.example.target", MiPushTargetResolver.fromIntentPayload(alternateKey))

        val nested = Intent(MiPushDeliveryHook.ACTION_RECEIVE_MESSAGE)
            .putExtra("wrapped_intent", Intent().putExtra("data", payload))
        assertEquals("com.example.target", MiPushTargetResolver.fromIntentPayload(nested))
    }

    @Test
    fun nestedBundleAndSelectorPayloadsAreResolvedWithoutDependingOnExtraNames() {
        val payload = thriftContainer(stringField(6, "com.example.target"))
        val nestedBundle = Intent().putExtra(
            "wrapper",
            Bundle().apply { putByteArray("data", payload) },
        )
        assertEquals("com.example.target", MiPushTargetResolver.fromIntentPayload(nestedBundle))

        val withSelector = Intent().apply {
            selector = Intent().putExtra("data", payload)
        }
        assertEquals("com.example.target", MiPushTargetResolver.fromIntentPayload(withSelector))
    }

    @Test
    fun packageLookingTextNeverSubstitutesForAMissingOrMalformedContainerField() {
        val missingTarget = Intent().putExtra(
            "mipush_payload",
            thriftContainer(stringField(5, "com.example.decoy")),
        )
        assertNull(MiPushTargetResolver.fromIntentPayload(missingTarget))
        assertNull(
            MiPushTargetResolver.fromIntentPayload(
                Intent().putExtra("push_payload", "com.example.decoy".toByteArray()),
            ),
        )
        assertNull(
            MiPushTargetResolver.fromIntentPayload(
                Intent().putExtra(
                    "mipush_payload",
                    thriftContainer(stringField(6, "com.example.target")) + byteArrayOf(1),
                ),
            ),
        )
    }

    @Test
    fun conflictingStructuredTargetsAreRejectedRegardlessOfExtraNames() {
        val conflicting = Intent()
            .putExtra("mipush_payload", thriftContainer(stringField(6, "com.example.first")))
            .putExtra("key_message", thriftContainer(stringField(6, "com.example.second")))
        assertNull(MiPushTargetResolver.fromIntentPayload(conflicting))

        val repeatedTarget = Intent()
            .putExtra("mipush_payload", thriftContainer(stringField(6, "com.example.target")))
            .putExtra("key_message", thriftContainer(stringField(6, "com.example.target")))
        assertEquals("com.example.target", MiPushTargetResolver.fromIntentPayload(repeatedTarget))
    }

    private fun readPackageName(bytes: ByteArray): String? {
        val method = MiPushTargetResolver::class.java
            .getDeclaredMethod("readPackageNameField", ByteArray::class.java)
            .apply { isAccessible = true }
        return method.invoke(null, bytes) as String?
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
}
