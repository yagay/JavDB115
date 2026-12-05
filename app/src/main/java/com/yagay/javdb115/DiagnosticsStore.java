package com.yagay.javdb115;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.List;

final class DiagnosticsStore {
    private static final int MAX_FILE_BYTES = 256 * 1024;
    private static final String CURRENT = "diagnostics.log";
    private static final String PREVIOUS = "diagnostics.previous.log";
    private static final String PREFS = "diagnostics";

    private DiagnosticsStore() {}

    static boolean enabled(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("enabled", true);
    }

    static boolean webLookupEnabled(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("web_lookup", false);
    }

    static synchronized void setWebLookupEnabled(Context context, boolean enabled) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("web_lookup", enabled).apply();
    }

    static boolean deepEnabled(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("deep_probe", true);
    }

    static synchronized void setDeepEnabled(Context context, boolean enabled) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("deep_probe", enabled).apply();
    }

    static synchronized void setEnabled(Context context, boolean enabled) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("enabled", enabled).apply();
    }

    static synchronized boolean append(Context context, List<String> rows) throws IOException {
        if (!enabled(context) || rows.isEmpty()) return false;
        StringBuilder payload = new StringBuilder();
        for (String row : rows) payload.append(Instant.now()).append(' ').append(row).append('\n');
        File file = new File(context.getFilesDir(), CURRENT);
        byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
        if (file.length() + bytes.length > MAX_FILE_BYTES) {
            Files.move(file.toPath(), new File(context.getFilesDir(), PREVIOUS).toPath(),
                    StandardCopyOption.REPLACE_EXISTING);
        }
        Files.write(file.toPath(), bytes, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        return true;
    }

    static synchronized String snapshot(Context context) throws IOException {
        StringBuilder result = new StringBuilder();
        for (String name : List.of(PREVIOUS, CURRENT)) {
            File file = new File(context.getFilesDir(), name);
            if (file.isFile()) result.append(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        }
        return result.toString();
    }

    static synchronized void clear(Context context) throws IOException {
        for (String name : List.of(PREVIOUS, CURRENT))
            Files.deleteIfExists(new File(context.getFilesDir(), name).toPath());
    }
}
