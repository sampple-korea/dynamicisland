package dev.android.dynamicisland.island.source;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.function.Function;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Finds a method in an app's dex files by what its code refers to, as an app's own class names change with every
 * update. shortcut: code units are matched without decoding instructions, so a match is always checked against the
 * tables it points into; decode properly if a wrong match ever turns up.
 */
final class DexScan {
    /** A method, by the names it has in the installed version. */
    record Target(String className, String method) { }

    private static final int CONST_STRING = 0x1a;
    private static final int CONST_STRING_JUMBO = 0x1b;
    private static final int NEW_INSTANCE = 0x22;
    private static final int INVOKE_STATIC = 0x71;
    private static final int INVOKE_INTERFACE = 0x72;
    private static final int INVOKE_STATIC_RANGE = 0x77;
    /** Code units between a string and the call it is passed to. */
    private static final int CALL_DISTANCE = 40;

    private final ByteBuffer dex;

    DexScan(byte[] bytes) {
        dex = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }

    /** The first answer {@code search} gives for a dex file of the APK, or null. */
    static Target inApk(String apk, Function<DexScan, Target> search) throws IOException {
        try (ZipFile zip = new ZipFile(apk)) {
            for (Enumeration<? extends ZipEntry> entries = zip.entries(); entries.hasMoreElements(); ) {
                ZipEntry entry = entries.nextElement();
                if (!entry.getName().matches("classes\\d*\\.dex")) continue;
                byte[] bytes = new byte[(int) entry.getSize()];
                try (InputStream in = zip.getInputStream(entry)) {
                    for (int read, at = 0; at < bytes.length && (read = in.read(bytes, at, bytes.length - at)) > 0; ) at += read;
                }
                Target found = search.apply(new DexScan(bytes));
                if (found != null) return found;
            }
        }
        return null;
    }

    /** The static method, taking a String, that {@code text} is passed to. */
    Target callTakingString(String text) {
        int string = stringIndex(text);
        if (string < 0 || string > 0xffff) return null;
        return eachMethod((method, code, size) -> {
            for (int i = 0; i + 1 < size; i++) {
                if (op(code, i) != CONST_STRING || unit(code, i + 1) != string) continue;
                for (int k = i + 2; k < Math.min(size - 1, i + CALL_DISTANCE); k++) {
                    int op = op(code, k);
                    int called = unit(code, k + 1);
                    if ((op == INVOKE_STATIC || op == INVOKE_STATIC_RANGE) && called < dex.getInt(88) && takesString(called)) return target(called);
                }
            }
            return null;
        });
    }

    /** The first method taking a String whose code refers to {@code text}. */
    Target loadingString(String text) {
        int string = stringIndex(text);
        if (string < 0) return null;
        return eachMethod((method, code, size) -> {
            if (!takesString(method)) return null;
            for (int i = 0; i + 1 < size; i++) {
                int op = op(code, i);
                if (op == CONST_STRING && unit(code, i + 1) == string
                        || op == CONST_STRING_JUMBO && i + 2 < size && (unit(code, i + 1) | unit(code, i + 2) << 16) == string) return target(method);
            }
            return null;
        });
    }

    /** The method that creates a {@code type} (a descriptor) and calls an interface method named {@code name}. */
    Target creatingAndCalling(String type, String name) {
        int typeIndex = -1;
        for (int i = 0; i < dex.getInt(64) && typeIndex < 0; i++) if (type.equals(type(i))) typeIndex = i;
        if (typeIndex < 0) return null;
        int wanted = typeIndex;
        return eachMethod((method, code, size) -> {
            boolean creates = false;
            boolean calls = false;
            for (int i = 0; i + 1 < size; i++) {
                int next = unit(code, i + 1);
                creates |= op(code, i) == NEW_INSTANCE && next == wanted;
                calls |= op(code, i) == INVOKE_INTERFACE && next < dex.getInt(88) && name.equals(methodName(next));
            }
            return creates && calls ? target(method) : null;
        });
    }

    private interface Visitor { Target visit(int method, int code, int size); }

    private Target eachMethod(Visitor visitor) {
        for (int i = 0; i < dex.getInt(96); i++) {
            int data = dex.getInt(dex.getInt(100) + 32 * i + 24);
            if (data == 0) continue;
            dex.position(data);
            int fields = uleb() + uleb();
            int direct = uleb();
            int virtual = uleb();
            for (int f = 0; f < fields; f++) { uleb(); uleb(); }
            int method = 0;
            for (int m = 0; m < direct + virtual; m++) {
                if (m == direct) method = 0; // the virtual methods count from zero again
                method += uleb();
                uleb();
                int code = uleb();
                if (code == 0) continue;
                Target found = visitor.visit(method, code + 16, dex.getInt(code + 12));
                if (found != null) return found;
            }
        }
        return null;
    }

    private int unit(int code, int index) { return dex.getShort(code + 2 * index) & 0xffff; }

    private int op(int code, int index) { return unit(code, index) & 0xff; }

    private int uleb() {
        int value = 0;
        for (int shift = 0; ; shift += 7) {
            int b = dex.get();
            value |= (b & 0x7f) << shift;
            if (b >= 0) return value;
        }
    }

    private boolean takesString(int method) {
        int proto = dex.getInt(76) + 12 * (dex.getShort(dex.getInt(92) + 8 * method + 2) & 0xffff);
        int parameters = dex.getInt(proto + 8);
        for (int i = 0; parameters != 0 && i < dex.getInt(parameters); i++) {
            if ("Ljava/lang/String;".equals(type(dex.getShort(parameters + 4 + 2 * i) & 0xffff))) return true;
        }
        return false;
    }

    private Target target(int method) {
        String type = type(dex.getShort(dex.getInt(92) + 8 * method) & 0xffff);
        return new Target(type.substring(1, type.length() - 1).replace('/', '.'), methodName(method));
    }

    private String methodName(int method) { return string(dex.getInt(dex.getInt(92) + 8 * method + 4)); }

    private String type(int index) { return string(dex.getInt(dex.getInt(68) + 4 * index)); }

    private int stringIndex(String text) {
        for (int i = 0; i < dex.getInt(56); i++) if (text.equals(string(i))) return i;
        return -1;
    }

    private String string(int index) {
        int start = dex.getInt(dex.getInt(60) + 4 * index);
        while (dex.get(start++) < 0) { } // skips the length
        int end = start;
        while (dex.get(end) != 0) end++;
        return new String(dex.array(), start, end - start, StandardCharsets.UTF_8);
    }
}
