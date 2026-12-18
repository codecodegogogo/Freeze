package com.aistra.hail.xposed;

import android.content.Intent;
import android.os.Bundle;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/** Extracts the client package only from a MiPush Thrift container payload. */
final class MiPushTargetResolver {
    private static final int PACKAGE_NAME_FIELD_ID = 6;
    private static final int MAX_BUNDLE_DEPTH = 3;
    private static final int MAX_THRIFT_DEPTH = 8;
    private static final int MAX_CONTAINER_SIZE = 10_000;
    private static final int MAX_STRING_BYTES = 64 * 1024;

    private MiPushTargetResolver() {}

    static String fromIntentPayload(Intent intent) {
        if (intent == null) return null;
        Set<String> packages = new HashSet<>();
        collectIntentPayloads(intent, packages, 0);
        return packages.size() == 1 ? packages.iterator().next() : null;
    }

    private static void collectIntentPayloads(Intent intent, Set<String> packages, int depth) {
        if (intent == null || depth > MAX_BUNDLE_DEPTH) return;
        try {
            collectBundlePayloads(intent.getExtras(), packages, depth);
            Intent selector = intent.getSelector();
            if (selector != null && selector != intent) {
                collectIntentPayloads(selector, packages, depth + 1);
            }
        } catch (RuntimeException ignored) {
            // Do not guess a target from an unreadable Intent.
        }
    }

    private static void collectBundlePayloads(Bundle bundle, Set<String> packages, int depth) {
        if (bundle == null || depth > MAX_BUNDLE_DEPTH) return;
        try {
            for (String key : bundle.keySet()) {
                Object value;
                try {
                    value = bundle.get(key);
                } catch (RuntimeException ignored) {
                    continue;
                }
                if (value instanceof Bundle) {
                    collectBundlePayloads((Bundle) value, packages, depth + 1);
                } else if (value instanceof Intent) {
                    collectIntentPayloads((Intent) value, packages, depth + 1);
                } else if (value instanceof byte[]) {
                    // Only the parsed container field is authoritative, never package-looking text.
                    String packageName = readPackageNameField((byte[]) value);
                    if (isPackageName(packageName)) packages.add(packageName);
                }
            }
        } catch (RuntimeException ignored) {
            // A malformed/unparcelable extra is not a reliable target signal.
        }
    }

    private static String readPackageNameField(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return null;
        int offset = 0;
        String packageName = null;
        int fields = 0;
        try {
            while (offset < bytes.length && fields++ < MAX_CONTAINER_SIZE) {
                int type = bytes[offset++] & 0xff;
                if (type == 0) return offset == bytes.length ? packageName : null;
                if (offset + 2 > bytes.length) return null;
                int fieldId = readI16(bytes, offset);
                offset += 2;
                if (fieldId == PACKAGE_NAME_FIELD_ID) {
                    if (type != 11) return null;
                    String value = readString(bytes, offset);
                    if (value == null) return null;
                    int length = readI32(bytes, offset);
                    offset += 4 + length;
                    if (packageName != null && !packageName.equals(value)) return null;
                    packageName = value;
                } else {
                    offset = skipValue(bytes, offset, type, 0);
                    if (offset < 0) return null;
                }
            }
        } catch (RuntimeException ignored) {
            return null;
        }
        return null;
    }

    private static String readString(byte[] bytes, int offset) {
        if (offset + 4 > bytes.length) return null;
        int length = readI32(bytes, offset);
        int start = offset + 4;
        if (length < 0 || length > MAX_STRING_BYTES || start + length > bytes.length) return null;
        return new String(bytes, start, length, StandardCharsets.UTF_8);
    }

    private static int skipValue(byte[] bytes, int offset, int type, int depth) {
        if (depth > MAX_THRIFT_DEPTH) return -1;
        switch (type) {
            case 2:
            case 3:
                return boundedOffset(bytes, offset, 1);
            case 4:
            case 10:
                return boundedOffset(bytes, offset, 8);
            case 6:
                return boundedOffset(bytes, offset, 2);
            case 8:
                return boundedOffset(bytes, offset, 4);
            case 11:
                return skipBinary(bytes, offset);
            case 12:
                return skipStruct(bytes, offset, depth + 1);
            case 13:
                return skipMap(bytes, offset, depth + 1);
            case 14:
            case 15:
                return skipList(bytes, offset, depth + 1);
            default:
                return -1;
        }
    }

    private static int skipStruct(byte[] bytes, int offset, int depth) {
        int fields = 0;
        while (offset < bytes.length && fields++ < MAX_CONTAINER_SIZE) {
            int type = bytes[offset++] & 0xff;
            if (type == 0) return offset;
            if (offset + 2 > bytes.length) return -1;
            offset = skipValue(bytes, offset + 2, type, depth);
            if (offset < 0) return -1;
        }
        return -1;
    }

    private static int skipMap(byte[] bytes, int offset, int depth) {
        if (offset + 6 > bytes.length) return -1;
        int keyType = bytes[offset++] & 0xff;
        int valueType = bytes[offset++] & 0xff;
        int size = readI32(bytes, offset);
        offset += 4;
        if (size < 0 || size > MAX_CONTAINER_SIZE) return -1;
        for (int i = 0; i < size; i++) {
            offset = skipValue(bytes, offset, keyType, depth);
            if (offset < 0) return -1;
            offset = skipValue(bytes, offset, valueType, depth);
            if (offset < 0) return -1;
        }
        return offset;
    }

    private static int skipList(byte[] bytes, int offset, int depth) {
        if (offset + 5 > bytes.length) return -1;
        int itemType = bytes[offset++] & 0xff;
        int size = readI32(bytes, offset);
        offset += 4;
        if (size < 0 || size > MAX_CONTAINER_SIZE) return -1;
        for (int i = 0; i < size; i++) {
            offset = skipValue(bytes, offset, itemType, depth);
            if (offset < 0) return -1;
        }
        return offset;
    }

    private static int skipBinary(byte[] bytes, int offset) {
        if (offset + 4 > bytes.length) return -1;
        int length = readI32(bytes, offset);
        int start = offset + 4;
        if (length < 0 || length > MAX_STRING_BYTES || start + length > bytes.length) return -1;
        return start + length;
    }

    private static int boundedOffset(byte[] bytes, int offset, int count) {
        int result = offset + count;
        return result <= bytes.length ? result : -1;
    }

    private static int readI16(byte[] bytes, int offset) {
        return (short) (((bytes[offset] & 0xff) << 8) | (bytes[offset + 1] & 0xff));
    }

    private static int readI32(byte[] bytes, int offset) {
        return ((bytes[offset] & 0xff) << 24)
                | ((bytes[offset + 1] & 0xff) << 16)
                | ((bytes[offset + 2] & 0xff) << 8)
                | (bytes[offset + 3] & 0xff);
    }

    private static boolean isPackageName(String value) {
        return value != null
                && value.matches("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+");
    }
}
