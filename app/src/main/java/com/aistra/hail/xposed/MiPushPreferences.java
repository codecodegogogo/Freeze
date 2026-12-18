package com.aistra.hail.xposed;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;

import com.aistra.hail.BuildConfig;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

final class MiPushPreferences {
    private static final String XMSF_PACKAGE = "com.xiaomi.xmsf";
    static final String KEY_ENABLED = "mipush_enhance";
    static final String PROVIDER_AUTHORITY = BuildConfig.APPLICATION_ID + ".mipush";
    static final String ACTION_SETTINGS_CHANGED = BuildConfig.APPLICATION_ID
            + ".action.MIPUSH_SETTINGS_CHANGED";
    static final String METHOD_IS_ENABLED = "is_enabled";
    static final String METHOD_IS_ENABLED_FOR_PACKAGE = "is_enabled_for_package";
    static final String KEY_ENABLED_FOR_PACKAGE = "enabled_for_package";
    static final String KEY_DISABLED_PACKAGES = "disabled_packages";
    static final String METHOD_GET_DISABLED_PACKAGES = "get_disabled_packages";
    static final String METHOD_GET_POLICY = "get_policy";
    static final String KEY_POLICY_REVISION = "policy_revision";

    private static final long RELOAD_INTERVAL_MS = 5000L;
    private static final MiPushDeliveryPolicy.Snapshot INITIAL_POLICY =
            new MiPushDeliveryPolicy.Snapshot(false, false, java.util.Collections.emptySet(), 0L);
    private static final AtomicReference<MiPushDeliveryPolicy.Snapshot> policy =
            new AtomicReference<>(INITIAL_POLICY);
    private static final AtomicBoolean refreshInFlight = new AtomicBoolean();
    private static final AtomicBoolean receiverRegistered = new AtomicBoolean();
    private static final AtomicLong refreshGeneration = new AtomicLong();
    private static final AtomicLong lastRefreshAttempt = new AtomicLong(-RELOAD_INTERVAL_MS);
    private static final AtomicLong lastReceiverAttempt = new AtomicLong(-RELOAD_INTERVAL_MS);
    private static final Object policyUpdateLock = new Object();

    // Guarded by policyUpdateLock. A new generation also permits an authoritative source restart
    // to begin again at a lower provider revision; stale requests cannot cross that generation.
    private static long appliedGeneration = -1L;
    private static volatile Context clientContext;
    private static volatile ClassLoader hookClassLoader;
    private static volatile String processName;
    private static volatile BroadcastReceiver settingsReceiver;
    private static volatile boolean receiverWarned;
    private static volatile boolean providerWarned;
    private static volatile boolean bundleWarned;

    private MiPushPreferences() {}

    // Hook callbacks only read this immutable cache; provider I/O always runs on a worker thread.
    static MiPushDeliveryPolicy.Snapshot deliverySnapshot() {
        scheduleRefreshIfStale();
        return policy.get();
    }

    static boolean isEnabled() {
        MiPushDeliveryPolicy.Snapshot current = deliverySnapshot();
        return current.initialized && current.enabled;
    }

    static boolean isPackageDisabled(String packageName) {
        return packageName != null && deliverySnapshot().disabledPackages.contains(packageName);
    }

    static boolean isEnabledForPackage(String packageName) {
        if (packageName == null
                || "android".equals(packageName)
                || XMSF_PACKAGE.equals(packageName)
                || BuildConfig.APPLICATION_ID.equals(packageName)) {
            return true;
        }
        MiPushDeliveryPolicy.Snapshot current = deliverySnapshot();
        return !MiPushDeliveryPolicy.shouldBlock(current, true, packageName);
    }

    static void setClientContext(Context context) {
        Context applicationContext = applicationContextOrSelf(context);
        if (applicationContext != null && !isValidProcessContext(applicationContext)) {
            return;
        }
        synchronized (policyUpdateLock) {
            Context previous = clientContext;
            clientContext = applicationContext;
            if (previous != applicationContext) refreshGeneration.incrementAndGet();
        }
        if (applicationContext != null) {
            lastReceiverAttempt.set(-RELOAD_INTERVAL_MS);
            registerSettingsReceiver(applicationContext);
        }
        lastRefreshAttempt.set(-RELOAD_INTERVAL_MS);
        scheduleRefreshIfStale();
    }

    static void setClassLoader(ClassLoader classLoader) {
        hookClassLoader = classLoader;
        if (isXmsfProcess()) scheduleRefreshIfStale();
    }

    static void setProcessName(String name) {
        processName = name;
        if (isXmsfProcess()) scheduleRefreshIfStale();
    }

    static String getProcessName() {
        return processName;
    }

    /** Broadcasts are untrusted refresh signals; their payload never becomes policy authority. */
    static void updateFromBroadcast(Intent intent) {
        if (intent == null || !ACTION_SETTINGS_CHANGED.equals(intent.getAction())) return;
        invalidateRefreshGeneration();
        lastRefreshAttempt.set(-RELOAD_INTERVAL_MS);
        scheduleRefreshIfStale();
    }

    private static void invalidateRefreshGeneration() {
        synchronized (policyUpdateLock) {
            refreshGeneration.incrementAndGet();
        }
    }

    private static void scheduleRefreshIfStale() {
        Context context = resolveClientContext();
        if (context == null) return;
        registerSettingsReceiver(context);

        long now = SystemClock.uptimeMillis();
        long lastAttempt = lastRefreshAttempt.get();
        if (now - lastAttempt < RELOAD_INTERVAL_MS) return;
        if (!refreshInFlight.compareAndSet(false, true)) return;

        now = SystemClock.uptimeMillis();
        lastAttempt = lastRefreshAttempt.get();
        if (now - lastAttempt < RELOAD_INTERVAL_MS
                || !lastRefreshAttempt.compareAndSet(lastAttempt, now)) {
            refreshInFlight.set(false);
            if (SystemClock.uptimeMillis() - lastRefreshAttempt.get() >= RELOAD_INTERVAL_MS) {
                scheduleRefreshIfStale();
            }
            return;
        }

        final long requestGeneration;
        synchronized (policyUpdateLock) {
            if (clientContext != context) {
                requestGeneration = -1L;
            } else {
                requestGeneration = refreshGeneration.get();
            }
        }
        if (requestGeneration < 0L) {
            refreshInFlight.set(false);
            lastRefreshAttempt.set(-RELOAD_INTERVAL_MS);
            scheduleRefreshIfStale();
            return;
        }
        Thread refreshThread = new Thread(() -> {
            boolean staleRequest = false;
            try {
                MiPushDeliveryPolicy.Snapshot refreshed = readPolicyFromProvider(context);
                if (refreshed != null) {
                    applyAuthoritativePolicy(refreshed, requestGeneration);
                }
            } finally {
                refreshInFlight.set(false);
                synchronized (policyUpdateLock) {
                    staleRequest = requestGeneration != refreshGeneration.get();
                }
                if (staleRequest) {
                    lastRefreshAttempt.set(-RELOAD_INTERVAL_MS);
                    scheduleRefreshIfStale();
                }
            }
        }, "Freeze-MiPush-policy");
        refreshThread.setDaemon(true);
        refreshThread.start();
    }

    private static boolean applyAuthoritativePolicy(
            MiPushDeliveryPolicy.Snapshot refreshed,
            long requestGeneration) {
        final boolean changed;
        synchronized (policyUpdateLock) {
            if (requestGeneration != refreshGeneration.get()) return false;

            MiPushDeliveryPolicy.Snapshot current = policy.get();
            if (appliedGeneration == requestGeneration
                    && current.initialized
                    && refreshed.revision < current.revision) {
                return false;
            }
            changed = !current.initialized
                    || current.enabled != refreshed.enabled
                    || current.revision != refreshed.revision
                    || !current.disabledPackages.equals(refreshed.disabledPackages);
            policy.set(refreshed);
            appliedGeneration = requestGeneration;
        }
        providerWarned = false;
        bundleWarned = false;
        if (changed) {
            logMessage("Freeze-MiPush/policy: applied process=" + processName
                    + " enabled=" + refreshed.enabled
                    + " disabledCount=" + refreshed.disabledPackages.size()
                    + " rev=" + refreshed.revision);
        }
        return true;
    }

    private static MiPushDeliveryPolicy.Snapshot readPolicyFromProvider(Context context) {
        try {
            Bundle result = context.getContentResolver().call(
                    Uri.parse("content://" + PROVIDER_AUTHORITY),
                    METHOD_GET_POLICY,
                    null,
                    null);
            if (result == null) return invalidPolicyBundle("provider returned no bundle");

            Object enabledValue = result.get(KEY_ENABLED);
            Object packagesValue = result.get(KEY_DISABLED_PACKAGES);
            Object revisionValue = result.get(KEY_POLICY_REVISION);
            if (!(enabledValue instanceof Boolean)
                    || !(packagesValue instanceof ArrayList<?>)) {
                return invalidPolicyBundle("provider returned an incomplete policy");
            }
            if (!(revisionValue instanceof Long) || ((Long) revisionValue) < 0L) {
                return invalidPolicyBundle("provider returned an invalid revision");
            }

            Set<String> disabledPackages = new HashSet<>();
            for (Object value : (ArrayList<?>) packagesValue) {
                if (!(value instanceof String) || ((String) value).isEmpty()) {
                    return invalidPolicyBundle("provider returned an invalid package list");
                }
                disabledPackages.add((String) value);
            }
            return new MiPushDeliveryPolicy.Snapshot(
                    true,
                    (Boolean) enabledValue,
                    disabledPackages,
                    (Long) revisionValue);
        } catch (Throwable error) {
            warnProviderOnce("cannot query complete MiPush policy: " + error);
            return null;
        }
    }

    private static MiPushDeliveryPolicy.Snapshot invalidPolicyBundle(String reason) {
        warnBundleOnce("cannot apply MiPush policy: " + reason);
        return null;
    }

    private static Context resolveClientContext() {
        Context context = clientContext;
        if (context != null && isValidProcessContext(context)) return context;
        if (context != null) {
            synchronized (policyUpdateLock) {
                if (clientContext == context) {
                    clientContext = null;
                    refreshGeneration.incrementAndGet();
                }
            }
        }

        ClassLoader classLoader = hookClassLoader;
        if (classLoader == null) return null;
        Context resolved = null;
        try {
            Class<?> activityThread = XposedHelpers.findClass(
                    "android.app.ActivityThread",
                    classLoader);
            Object application = XposedHelpers.callStaticMethod(activityThread, "currentApplication");
            if (application instanceof Context) {
                Context candidate = applicationContextOrSelf((Context) application);
                if (isValidProcessContext(candidate)) {
                    resolved = candidate;
                }
            }
            if (resolved == null && isSystemServerProcess()) {
                Object currentThread = XposedHelpers.callStaticMethod(
                        activityThread,
                        "currentActivityThread");
                if (currentThread != null) {
                    Object sysCtx = XposedHelpers.callMethod(currentThread, "getSystemContext");
                    if (sysCtx instanceof Context) {
                        Context candidate = applicationContextOrSelf((Context) sysCtx);
                        if (isValidProcessContext(candidate)) {
                            resolved = candidate;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (resolved != null) {
            synchronized (policyUpdateLock) {
                Context previous = clientContext;
                clientContext = resolved;
                if (previous != resolved) refreshGeneration.incrementAndGet();
            }
            lastRefreshAttempt.set(-RELOAD_INTERVAL_MS);
            lastReceiverAttempt.set(-RELOAD_INTERVAL_MS);
            registerSettingsReceiver(resolved);
        }
        return resolved;
    }

    private static boolean isValidProcessContext(Context context) {
        if (context == null) return false;
        if (!isXmsfProcess()) return true;
        try {
            return XMSF_PACKAGE.equals(context.getPackageName());
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Context applicationContextOrSelf(Context context) {
        if (context == null) return null;
        try {
            Context applicationContext = context.getApplicationContext();
            return applicationContext == null ? context : applicationContext;
        } catch (Throwable ignored) {
            return context;
        }
    }

    private static boolean isXmsfProcess() {
        String name = processName;
        return name != null && (XMSF_PACKAGE.equals(name) || name.startsWith(XMSF_PACKAGE + ":"));
    }

    private static boolean isSystemServerProcess() {
        return "android".equals(processName);
    }

    private static void registerSettingsReceiver(Context context) {
        if (!isXmsfProcess() || !isValidProcessContext(context)) return;
        if (receiverRegistered.get()) return;
        long now = SystemClock.uptimeMillis();
        long lastAttempt = lastReceiverAttempt.get();
        if (now - lastAttempt < RELOAD_INTERVAL_MS) return;
        if (!lastReceiverAttempt.compareAndSet(lastAttempt, now)) return;
        if (!receiverRegistered.compareAndSet(false, true)) return;

        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                updateFromBroadcast(intent);
            }
        };
        try {
            IntentFilter filter = new IntentFilter(ACTION_SETTINGS_CHANGED);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                context.registerReceiver(receiver, filter);
            }
            settingsReceiver = receiver;
            receiverWarned = false;
            logMessage("Freeze-MiPush/policy: registered switch receiver in " + processName);
        } catch (Throwable error) {
            receiverRegistered.set(false);
            warnReceiverOnce("cannot register switch receiver: " + error);
        }
    }

    private static void warnReceiverOnce(String message) {
        if (receiverWarned) return;
        receiverWarned = true;
        logMessage("Freeze-MiPush/reference: " + message);
    }

    private static void warnProviderOnce(String message) {
        if (providerWarned) return;
        providerWarned = true;
        logMessage("Freeze-MiPush/reference: " + message);
    }

    private static void warnBundleOnce(String message) {
        if (bundleWarned) return;
        bundleWarned = true;
        logMessage("Freeze-MiPush/reference: " + message);
    }

    private static void logMessage(String message) {
        try {
            XposedBridge.log(message);
        } catch (Throwable ignored) {
        }
    }

    // Package-private test seams apply a provider-authoritative snapshot without exposing a bypass
    // through any Android or Xposed-facing API.
    static void applyAuthoritativeSnapshotForTest(MiPushDeliveryPolicy.Snapshot snapshot) {
        if (snapshot == null || !snapshot.initialized) {
            throw new IllegalArgumentException("an initialized policy snapshot is required");
        }
        synchronized (policyUpdateLock) {
            long generation = refreshGeneration.incrementAndGet();
            policy.set(snapshot);
            appliedGeneration = generation;
        }
    }

    static boolean applyProviderSnapshotForTest(MiPushDeliveryPolicy.Snapshot snapshot) {
        if (snapshot == null || !snapshot.initialized) {
            throw new IllegalArgumentException("an initialized policy snapshot is required");
        }
        return applyAuthoritativePolicy(snapshot, refreshGeneration.get());
    }

    static boolean isRefreshInFlightForTest() {
        return refreshInFlight.get();
    }

    static void resetForTests() {
        synchronized (policyUpdateLock) {
            refreshGeneration.incrementAndGet();
            appliedGeneration = -1L;
            policy.set(INITIAL_POLICY);
        }
        refreshInFlight.set(false);
        receiverRegistered.set(false);
        lastRefreshAttempt.set(-RELOAD_INTERVAL_MS);
        lastReceiverAttempt.set(-RELOAD_INTERVAL_MS);
        clientContext = null;
        hookClassLoader = null;
        processName = null;
        settingsReceiver = null;
        receiverWarned = false;
        providerWarned = false;
        bundleWarned = false;
    }
}
