package com.aistra.hail.xposed;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/** Blocks confirmed MiPush delivery at XMSF's outgoing framework IPC boundary. */
final class MiPushDeliveryHook extends XC_MethodHook {
    static final String ACTION_RECEIVE_MESSAGE = "com.xiaomi.mipush.RECEIVE_MESSAGE";
    static final String ACTION_MESSAGE_ARRIVED = "com.xiaomi.mipush.MESSAGE_ARRIVED";
    static final String MIPUSH_CHANNEL_PREFIX = "mipush|";

    private static final String XMSF_PACKAGE = "com.xiaomi.xmsf";
    private static final String ACTIVITY_MANAGER_PROXY = "android.app.IActivityManager$Stub$Proxy";
    private static final String NOTIFICATION_MANAGER_PROXY = "android.app.INotificationManager$Stub$Proxy";
    private static final AtomicBoolean installStarted = new AtomicBoolean();
    private static final AtomicBoolean receiverCallbackWarningLogged = new AtomicBoolean();
    private static final AtomicBoolean unknownTargetWarningLogged = new AtomicBoolean();
    private static final AtomicLong unknownTargetPasses = new AtomicLong();

    private MiPushDeliveryHook() {}

    static void install(ClassLoader classLoader) {
        if (!installStarted.compareAndSet(false, true)) return;
        hookProxyMethods(ACTIVITY_MANAGER_PROXY, classLoader, "broadcastIntent");
        hookProxyMethods(ACTIVITY_MANAGER_PROXY, classLoader, "broadcastIntentWithFeature");
        hookProxyMethods(ACTIVITY_MANAGER_PROXY, classLoader, "startService");
        hookProxyMethods(NOTIFICATION_MANAGER_PROXY, classLoader, "enqueueNotificationWithTag");
    }

    private static void hookProxyMethods(String className, ClassLoader classLoader, String methodName) {
        final Class<?> proxyClass;
        try {
            proxyClass = XposedHelpers.findClass(className, classLoader);
        } catch (Throwable error) {
            XposedBridge.log("Freeze-MiPush/delivery: cannot find " + className + ": " + error);
            return;
        }

        int hooked = 0;
        try {
            for (Method method : proxyClass.getDeclaredMethods()) {
                if (!methodName.equals(method.getName())) continue;
                if (resolveSignature(method) == null) {
                    XposedBridge.log("Freeze-MiPush/delivery: unsupported "
                            + className + "." + method + "; overload not hooked");
                    continue;
                }
                XposedBridge.hookMethod(method, new MiPushDeliveryHook());
                hooked++;
            }
        } catch (Throwable error) {
            XposedBridge.log("Freeze-MiPush/delivery: hook failed for "
                    + className + "." + methodName + ": " + error);
            return;
        }
        if (hooked == 0) {
            XposedBridge.log("Freeze-MiPush/delivery: no verified overload for "
                    + className + "." + methodName);
        } else {
            XposedBridge.log("Freeze-MiPush/delivery: installed "
                    + className + "." + methodName + " overloads=" + hooked);
        }
    }

    @Override
    protected void beforeHookedMethod(MethodHookParam param) {
        if (!(param.method instanceof Method)) return;
        Signature signature = resolveSignature((Method) param.method);
        if (signature == null || param.args == null) return;

        MiPushDeliveryPolicy.Snapshot policy = MiPushPreferences.deliverySnapshot();
        switch (signature.kind) {
            case Signature.BROADCAST:
                handleBroadcast(param, signature, policy);
                break;
            case Signature.START_SERVICE:
                handleStartService(param, signature, policy);
                break;
            case Signature.ENQUEUE_NOTIFICATION:
                handleEnqueueNotification(param, signature, policy);
                break;
            default:
                break;
        }
    }

    private static void handleBroadcast(
            MethodHookParam param,
            Signature signature,
            MiPushDeliveryPolicy.Snapshot policy) {
        Intent intent = (Intent) param.args[signature.intentIndex];
        Route route = classifyIntent(intent);
        if (!route.confirmed) return;
        noteUnknownTargetPass(policy, route.targetPackage, intent);

        Object receiver = param.args[signature.receiverIndex];
        if (applyBroadcastGate(
                param,
                intent,
                receiver,
                (Integer) param.args[signature.resultCodeIndex],
                (String) param.args[signature.resultDataIndex],
                (Bundle) param.args[signature.resultExtrasIndex],
                (Boolean) param.args[signature.orderedIndex],
                (Boolean) param.args[signature.stickyIndex],
                (Integer) param.args[signature.userIdIndex],
                policy)) {
            return;
        }
    }

    private static void handleStartService(
            MethodHookParam param,
            Signature signature,
            MiPushDeliveryPolicy.Snapshot policy) {
        Intent intent = (Intent) param.args[signature.intentIndex];
        Route route = classifyIntent(intent);
        if (!route.confirmed) return;
        noteUnknownTargetPass(policy, route.targetPackage, intent);
        applyStartServiceGate(param, intent, policy);
    }

    private static void handleEnqueueNotification(
            MethodHookParam param,
            Signature signature,
            MiPushDeliveryPolicy.Snapshot policy) {
        String pkg = param.args[signature.packageIndex] instanceof String
                ? (String) param.args[signature.packageIndex]
                : null;
        Notification notification = signature.notificationIndex >= 0
                && param.args[signature.notificationIndex] instanceof Notification
                ? (Notification) param.args[signature.notificationIndex]
                : null;
        String targetPackage = resolveNotificationTargetPackage(pkg, notification);
        if (targetPackage == null) return;
        applyNotificationGate(param, targetPackage, policy);
    }

    static String resolveNotificationTargetPackage(String pkg, Notification notification) {
        if (isValidPackageName(pkg) && !isInternalTarget(pkg)) {
            return pkg;
        }
        return extractMiPushChannelPackage(notification);
    }

    static boolean isMiPushNotification(Notification notification) {
        if (notification == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false;
        return isMiPushChannelId(notification.getChannelId());
    }

    static boolean isMiPushChannelId(String channelId) {
        return channelId != null && channelId.startsWith(MIPUSH_CHANNEL_PREFIX);
    }

    static String extractMiPushChannelPackage(Notification notification) {
        if (notification == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null;
        String channelId = notification.getChannelId();
        if (!isMiPushChannelId(channelId)) return null;
        int start = MIPUSH_CHANNEL_PREFIX.length();
        int end = channelId.indexOf('|', start);
        String candidate = end < 0 ? channelId.substring(start) : channelId.substring(start, end);
        return isValidPackageName(candidate) && !isInternalTarget(candidate) ? candidate : null;
    }

    static boolean applyNotificationGate(
            MethodHookParam param,
            String targetPackage,
            MiPushDeliveryPolicy.Snapshot policy) {
        if (!isValidPackageName(targetPackage) || isInternalTarget(targetPackage)) return false;
        if (!MiPushDeliveryPolicy.shouldBlock(policy, true, targetPackage)) return false;
        param.setResult(null);
        XposedBridge.log("Freeze-MiPush/delivery: blocked proxy notification target=" + targetPackage
                + " enabled=" + policy.enabled
                + " init=" + policy.initialized
                + " rev=" + policy.revision);
        return true;
    }

    static Route classifyIntent(Intent intent) {
        if (intent == null
                || !(ACTION_RECEIVE_MESSAGE.equals(intent.getAction())
                || ACTION_MESSAGE_ARRIVED.equals(intent.getAction()))) {
            return Route.unconfirmed();
        }

        Intent routedIntent = intent.getSelector() == null ? intent : intent.getSelector();
        String targetPackage = resolveClientPackage(routedIntent);
        if (targetPackage == null && routedIntent != intent) {
            targetPackage = resolveClientPackage(intent);
        }
        return Route.confirmed(targetPackage);
    }

    private static String resolveClientPackage(Intent intent) {
        if (intent == null) return null;
        ComponentName component = intent.getComponent();
        String packageName = intent.getPackage();
        String componentPackage = component == null ? null : component.getPackageName();
        boolean conflictingRoute = !TextUtils.isEmpty(packageName)
                && !TextUtils.isEmpty(componentPackage)
                && !packageName.equals(componentPackage);

        if (!conflictingRoute) {
            String explicitPackage = !TextUtils.isEmpty(componentPackage)
                    ? componentPackage
                    : packageName;
            if (isValidPackageName(explicitPackage) && !isInternalTarget(explicitPackage)) {
                return explicitPackage;
            }
        }

        String payloadPackage = MiPushTargetResolver.fromIntentPayload(intent);
        return isValidPackageName(payloadPackage) && !isInternalTarget(payloadPackage)
                ? payloadPackage
                : null;
    }

    static boolean shouldBlockBroadcast(
            MiPushDeliveryPolicy.Snapshot policy,
            Intent intent) {
        Route route = classifyIntent(intent);
        return route.confirmed
                && MiPushDeliveryPolicy.shouldBlock(policy, true, route.targetPackage);
    }

    static boolean applyBroadcastGate(
            MethodHookParam param,
            Intent intent,
            Object resultReceiver,
            int resultCode,
            String resultData,
            Bundle resultExtras,
            boolean ordered,
            boolean sticky,
            int userId,
            MiPushDeliveryPolicy.Snapshot policy) {
        if (!shouldBlockBroadcast(policy, intent)) return false;
        if (resultReceiver != null
                && !completeBroadcastReceiver(
                        resultReceiver,
                        intent,
                        resultCode,
                        resultData,
                        resultExtras,
                        ordered,
                        sticky,
                        userId)
                && receiverCallbackWarningLogged.compareAndSet(false, true)) {
            XposedBridge.log("Freeze-MiPush/delivery: cannot safely complete broadcast result; "
                    + "suppressing original broadcast");
        }
        param.setResult(0);
        return true;
    }

    static boolean applyStartServiceGate(
            MethodHookParam param,
            Intent intent,
            MiPushDeliveryPolicy.Snapshot policy) {
        Route route = classifyIntent(intent);
        if (!route.confirmed
                || !MiPushDeliveryPolicy.shouldBlock(policy, true, route.targetPackage)) {
            return false;
        }
        param.setResult((ComponentName) null);
        return true;
    }

    private static boolean completeBroadcastReceiver(
            Object receiver,
            Intent intent,
            int resultCode,
            String resultData,
            Bundle resultExtras,
            boolean ordered,
            boolean sticky,
            int userId) {
        try {
            Class<?> receiverInterface = findInterface(receiver.getClass(), "android.content.IIntentReceiver");
            if (receiverInterface == null) return false;
            Method performReceive = receiverInterface.getMethod(
                    "performReceive",
                    Intent.class,
                    int.class,
                    String.class,
                    Bundle.class,
                    boolean.class,
                    boolean.class,
                    int.class);
            if (performReceive.getReturnType() != Void.TYPE) return false;
            performReceive.invoke(
                    receiver,
                    intent,
                    resultCode,
                    resultData,
                    resultExtras,
                    ordered,
                    sticky,
                    userId);
            return true;
        } catch (Throwable error) {
            return false;
        }
    }

    private static Class<?> findInterface(Class<?> type, String interfaceName) {
        if (type == null) return null;
        for (Class<?> candidate : type.getInterfaces()) {
            if (interfaceName.equals(candidate.getName())) return candidate;
            Class<?> parent = findInterface(candidate, interfaceName);
            if (parent != null) return parent;
        }
        return findInterface(type.getSuperclass(), interfaceName);
    }

    private static void noteUnknownTargetPass(
            MiPushDeliveryPolicy.Snapshot policy,
            String targetPackage,
            Intent intent) {
        if (targetPackage != null || policy == null || !policy.initialized || !policy.enabled) return;
        long count = unknownTargetPasses.incrementAndGet();
        if (count == 1 && unknownTargetWarningLogged.compareAndSet(false, true)) {
            XposedBridge.log("Freeze-MiPush/delivery: confirmed MiPush event has no target package; "
                    + "route=" + describeRoute(intent) + "; global policy decides whether it is blocked");
        }
    }

    /** Logs route metadata only; never serializes extras or notification contents. */
    private static String describeRoute(Intent intent) {
        if (intent == null) return "intent=null";
        String packageName = intent.getPackage();
        ComponentName component = intent.getComponent();
        Intent selector = intent.getSelector();
        String selectorPackage = selector == null ? null : selector.getPackage();
        ComponentName selectorComponent = selector == null ? null : selector.getComponent();
        StringBuilder keys = new StringBuilder();
        Bundle extras = intent.getExtras();
        if (extras != null) {
            try {
                for (String key : extras.keySet()) {
                    if (keys.length() > 0) keys.append(',');
                    keys.append(key);
                }
            } catch (Throwable ignored) {
                keys.append("<unreadable>");
            }
        }
        return "action=" + intent.getAction()
                + ",package=" + packageName
                + ",component=" + (component == null ? null : component.flattenToShortString())
                + ",selectorPackage=" + selectorPackage
                + ",selectorComponent=" + (selectorComponent == null
                        ? null
                        : selectorComponent.flattenToShortString())
                + ",extraKeys=[" + keys + "]";
    }

    private static boolean isInternalTarget(String packageName) {
        return "android".equals(packageName)
                || XMSF_PACKAGE.equals(packageName)
                || com.aistra.hail.BuildConfig.APPLICATION_ID.equals(packageName);
    }

    private static boolean isValidPackageName(String packageName) {
        return packageName != null
                && packageName.matches("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+");
    }

    private static Signature resolveSignature(Method method) {
        return isSupportedSignature(
                method.getName(),
                method.getReturnType().getName(),
                typeNames(method.getParameterTypes()));
    }

    static boolean isSupportedSignatureForTest(
            String methodName,
            String returnTypeName,
            String... parameterTypeNames) {
        return isSupportedSignature(methodName, returnTypeName, parameterTypeNames) != null;
    }

    private static Signature isSupportedSignature(
            String methodName,
            String returnTypeName,
            String[] parameterTypeNames) {
        if ("broadcastIntent".equals(methodName) || "broadcastIntentWithFeature".equals(methodName)) {
            if (!"int".equals(returnTypeName)) return null;
            boolean feature = "broadcastIntentWithFeature".equals(methodName);
            String[] withExclusions = new String[]{
                    "android.app.IApplicationThread", String.class.getName(),
                    Intent.class.getName(), String.class.getName(),
                    "android.content.IIntentReceiver", "int", String.class.getName(),
                    Bundle.class.getName(), String[].class.getName(), String[].class.getName(),
                    String[].class.getName(), "int", Bundle.class.getName(),
                    "boolean", "boolean", "int"};
            if (feature && matches(parameterTypeNames, withExclusions)) {
                return Signature.broadcast(2, 4, 5, 6, 7, 13, 14, 15);
            }
            String[] expected = feature
                    ? new String[]{
                            "android.app.IApplicationThread", String.class.getName(),
                            Intent.class.getName(), String.class.getName(),
                            "android.content.IIntentReceiver", "int", String.class.getName(),
                            Bundle.class.getName(), String[].class.getName(), "int",
                            Bundle.class.getName(), "boolean", "boolean", "int"}
                    : new String[]{
                            "android.app.IApplicationThread", Intent.class.getName(),
                            String.class.getName(), "android.content.IIntentReceiver", "int",
                            String.class.getName(), Bundle.class.getName(), String[].class.getName(),
                            "int", Bundle.class.getName(), "boolean", "boolean", "int"};
            if (!matches(parameterTypeNames, expected)) return null;
            int offset = feature ? 2 : 1;
            return Signature.broadcast(offset, offset + 2, offset + 3, offset + 4,
                    offset + 5, offset + 9, offset + 10, offset + 11);
        }

        if ("startService".equals(methodName)) {
            String[] withFeature = new String[]{
                    "android.app.IApplicationThread", Intent.class.getName(),
                    String.class.getName(), "boolean", String.class.getName(),
                    String.class.getName(), "int"};
            String[] withoutFeature = new String[]{
                    "android.app.IApplicationThread", Intent.class.getName(),
                    String.class.getName(), "boolean", String.class.getName(), "int"};
            if (!ComponentName.class.getName().equals(returnTypeName)) return null;
            if (matches(parameterTypeNames, withFeature)) return Signature.startService(1);
            if (matches(parameterTypeNames, withoutFeature)) return Signature.startService(1);
            return null;
        }

        if ("enqueueNotificationWithTag".equals(methodName)) {
            if (!"void".equals(returnTypeName)) return null;
            if (parameterTypeNames == null
                    || parameterTypeNames.length < 5
                    || !String.class.getName().equals(parameterTypeNames[0])
                    || !String.class.getName().equals(parameterTypeNames[1])) {
                return null;
            }
            int notificationIndex = -1;
            for (int i = 2; i < parameterTypeNames.length; i++) {
                if (Notification.class.getName().equals(parameterTypeNames[i])) {
                    if (notificationIndex >= 0) return null;
                    notificationIndex = i;
                }
            }
            if (notificationIndex < 0) return null;
            return Signature.enqueueNotification(0, notificationIndex);
        }

        return null;
    }

    private static String[] typeNames(Class<?>[] types) {
        String[] names = new String[types.length];
        for (int i = 0; i < types.length; i++) names[i] = types[i].getName();
        return names;
    }

    private static boolean matches(String[] actual, String[] expected) {
        if (actual == null || actual.length != expected.length) return false;
        for (int i = 0; i < expected.length; i++) {
            if (!expected[i].equals(actual[i])) return false;
        }
        return true;
    }

    static final class Route {
        final boolean confirmed;
        final String targetPackage;

        private Route(boolean confirmed, String targetPackage) {
            this.confirmed = confirmed;
            this.targetPackage = targetPackage;
        }

        private static Route confirmed(String targetPackage) {
            return new Route(true, targetPackage);
        }

        private static Route unconfirmed() {
            return new Route(false, null);
        }
    }

    private static final class Signature {
        static final int BROADCAST = 1;
        static final int START_SERVICE = 2;
        static final int ENQUEUE_NOTIFICATION = 3;

        final int kind;
        final int intentIndex;
        final int receiverIndex;
        final int resultCodeIndex;
        final int resultDataIndex;
        final int resultExtrasIndex;
        final int orderedIndex;
        final int stickyIndex;
        final int userIdIndex;
        final int packageIndex;
        final int notificationIndex;

        private Signature(
                int kind,
                int intentIndex,
                int receiverIndex,
                int resultCodeIndex,
                int resultDataIndex,
                int resultExtrasIndex,
                int orderedIndex,
                int stickyIndex,
                int userIdIndex,
                int packageIndex,
                int notificationIndex) {
            this.kind = kind;
            this.intentIndex = intentIndex;
            this.receiverIndex = receiverIndex;
            this.resultCodeIndex = resultCodeIndex;
            this.resultDataIndex = resultDataIndex;
            this.resultExtrasIndex = resultExtrasIndex;
            this.orderedIndex = orderedIndex;
            this.stickyIndex = stickyIndex;
            this.userIdIndex = userIdIndex;
            this.packageIndex = packageIndex;
            this.notificationIndex = notificationIndex;
        }

        static Signature broadcast(
                int intentIndex,
                int receiverIndex,
                int resultCodeIndex,
                int resultDataIndex,
                int resultExtrasIndex,
                int orderedIndex,
                int stickyIndex,
                int userIdIndex) {
            // The feature ID is before the Intent only in broadcastIntentWithFeature.
            return new Signature(BROADCAST, intentIndex, receiverIndex, resultCodeIndex,
                    resultDataIndex, resultExtrasIndex, orderedIndex, stickyIndex, userIdIndex,
                    -1, -1);
        }

        static Signature startService(int intentIndex) {
            return new Signature(START_SERVICE, intentIndex, -1, -1, -1, -1,
                    -1, -1, -1, -1, -1);
        }

        static Signature enqueueNotification(int packageIndex, int notificationIndex) {
            return new Signature(ENQUEUE_NOTIFICATION, -1, -1, -1, -1, -1,
                    -1, -1, -1, packageIndex, notificationIndex);
        }
    }
}
