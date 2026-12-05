package com.yagay.javdb115;

import android.content.Context;
import android.content.SharedPreferences;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

/** Local positive-only cache. Only confirmed marks enter this store. */
final class LtxCache {
    private static final String PREFS = "javdb115_ltx_v1";
    private static final long HASH_TTL = 24L * 60 * 60 * 1000;
    private record Saved(long time, MagnetLookup.Evidence evidence) {}
    private static final Map<String, Saved> saved = new ConcurrentHashMap<>();
    private static volatile boolean ready;
    private static SharedPreferences prefs;

    private LtxCache() {}

    static void initialize(Context context, Runnable completion) {
        var worker = Executors.newSingleThreadExecutor();
        worker.execute(() -> {
            try {
                prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                for (var entry : prefs.getAll().entrySet()) {
                    if (!entry.getKey().matches("[0-9a-f]{64}") || !(entry.getValue() instanceof String value)) continue;
                    Saved item = decode(value);
                    if (item != null) saved.put(entry.getKey(), item);
                }
                BridgeDiagnostics.log("ltx_cache_loaded count=" + saved.size());
            } catch (RuntimeException error) {
                BridgeDiagnostics.log("ltx_cache_load_error type=" + error.getClass().getSimpleName());
            } finally {
                ready = true;
                completion.run();
                worker.shutdown();
            }
        });
    }

    static boolean isReady() { return ready; }

    private static String key(String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(MagnetLookup.canonicalCode(code).getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static boolean contains(String code) { return saved.containsKey(key(code)); }

    static MagnetLookup.Evidence freshEvidence(String code) {
        Saved item = saved.get(key(code));
        if (item == null || item.evidence.hashes().isEmpty()) return null;
        long age = System.currentTimeMillis() - item.time;
        return age >= 0 && age < HASH_TTL ? item.evidence : null;
    }

    // Visible-name evidence has no hash. Do not replace existing verified hash metadata.
    static synchronized boolean rememberMark(String code) {
        if (!ready || prefs == null) return false;
        String k = key(code);
        if (saved.containsKey(k)) return true;
        long time = System.currentTimeMillis();
        try {
            if (!prefs.edit().putString(k, time + "|").commit()) return false;
            saved.put(k, new Saved(time, new MagnetLookup.Evidence(true, Set.of())));
            BridgeDiagnostics.log("ltx_cache_saved success=true count=" + saved.size());
            return true;
        } catch (RuntimeException error) {
            BridgeDiagnostics.log("ltx_cache_save_error type=" + error.getClass().getSimpleName());
            return false;
        }
    }

    // Called on a catalogue worker; commit is off the UI thread.
    static synchronized void remember(String code, MagnetLookup.Evidence evidence) {
        if (!evidence.ltx()) return;
        String key = key(code);
        long time = System.currentTimeMillis();
        saved.put(key, new Saved(time, evidence));
        try {
            boolean written = prefs != null && prefs.edit()
                    .putString(key, time + "|" + String.join(",", evidence.hashes())).commit();
            BridgeDiagnostics.log("ltx_cache_saved success=" + written + " count=" + saved.size());
        } catch (RuntimeException error) {
            BridgeDiagnostics.log("ltx_cache_save_error type=" + error.getClass().getSimpleName());
        }
    }

    private static Saved decode(String value) {
        int split = value.indexOf('|');
        if (split <= 0) return null;
        try {
            long time = Long.parseLong(value.substring(0, split));
            if (time <= 0) return null;
            Set<String> hashes = new HashSet<>();
            for (String hash : value.substring(split + 1).split(",")) {
                if (hash.matches("[0-9a-f]{40}") && hashes.size() < 300) hashes.add(hash);
            }
            return new Saved(time, new MagnetLookup.Evidence(true, Set.copyOf(hashes)));
        } catch (NumberFormatException error) { return null; }
    }
}
