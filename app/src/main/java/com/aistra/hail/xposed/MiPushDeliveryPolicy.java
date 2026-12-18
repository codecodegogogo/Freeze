package com.aistra.hail.xposed;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Immutable policy snapshot and the fail-closed gate for confirmed MiPush deliveries. */
final class MiPushDeliveryPolicy {
    private MiPushDeliveryPolicy() {}

    static final class Snapshot {
        final boolean initialized;
        final boolean enabled;
        final Set<String> disabledPackages;
        final long revision;

        Snapshot(
                boolean initialized,
                boolean enabled,
                Set<String> disabledPackages,
                long revision) {
            if (revision < 0L) {
                throw new IllegalArgumentException("revision must not be negative");
            }
            this.initialized = initialized;
            this.enabled = enabled;
            Set<String> copy = new HashSet<>();
            if (disabledPackages != null) {
                for (String packageName : disabledPackages) {
                    if (packageName != null) copy.add(packageName);
                }
            }
            this.disabledPackages = Collections.unmodifiableSet(copy);
            this.revision = revision;
        }
    }

    static boolean shouldBlock(
            Snapshot policy,
            boolean confirmedMiPush,
            String targetPackage) {
        if (!confirmedMiPush) return false;
        if (policy == null || !policy.initialized || !policy.enabled) return true;
        return targetPackage != null
                && !targetPackage.isEmpty()
                && policy.disabledPackages.contains(targetPackage);
    }
}
