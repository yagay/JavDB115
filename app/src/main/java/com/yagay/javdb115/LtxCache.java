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

/** Durable confirmed history, stored in the existing host-private preferences.
 * Legacy positive records (time|hashes) migrate on read; no expiry or negative ownership. */
final class LtxCache {
    private static final String PREFS = "javdb115_ltx_v1";
    private record Saved(long time, MagnetLookup.Evidence evidence) {}
    private static final Map<String, Saved> saved = new ConcurrentHashMap<>();
    private static final Set<String> owned = ConcurrentHashMap.newKeySet();
    private static volatile boolean ready;
    private static SharedPreferences prefs;

    private LtxCache() {}

    static void initialize(Context context, Runnable completion) {
        var worker = Executors.newSingleThreadExecutor();
        worker.execute(() -> {
            try {
                prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                for (var entry : prefs.getAll().entrySet()) {
                    String key = entry.getKey();
                    if (key.matches("owned_[0-9a-f]{64}") && Boolean.TRUE.equals(entry.getValue())) {
                        owned.add(key.substring(6));
                    } else if (key.matches("[0-9a-f]{64}") && entry.getValue() instanceof String value) {
                        Saved item = decode(value);
                        if (item != null) saved.put(key, item);
                    }
                }
                BridgeDiagnostics.log("ltx_cache_loaded count=" + saved.size() + " owned=" + owned.size());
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

    static boolean contains(String code) {
        Saved item = saved.get(key(code));
        return item != null && item.evidence.ltx();
    }
    static boolean owns(String code) { return owned.contains(key(code)); }
    static MagnetLookup.Evidence knownEvidence(String code) {
        Saved item = saved.get(key(code));
        return item == null ? null : item.evidence;
    }

    static synchronized boolean rememberMark(String code) {
        return remember(code, new MagnetLookup.Evidence(true, Set.of()));
    }

    /** Merge verified hashes and LTX evidence; absence never overwrites a confirmed mark. */
    static synchronized boolean remember(String code, MagnetLookup.Evidence evidence) {
        if (!ready || prefs == null || (!evidence.ltx() && evidence.hashes().isEmpty())) return false;
        String k = key(code);
        Saved old = saved.get(k);
        Set<String> hashes = new HashSet<>();
        if (old != null) hashes.addAll(old.evidence.hashes());
        for (String hash : evidence.hashes())
            if (hash.matches("[0-9a-f]{40}") && hashes.size() < 300) hashes.add(hash);
        MagnetLookup.Evidence merged = new MagnetLookup.Evidence(
                evidence.ltx() || (old != null && old.evidence.ltx()), Set.copyOf(hashes));
        if (old != null && old.evidence.equals(merged)) return true;
        long time = System.currentTimeMillis();
        try {
            if (!prefs.edit().putString(k, time + "|" + (merged.ltx() ? "1" : "0")
                    + "|" + String.join(",", merged.hashes())).commit()) return false;
            saved.put(k, new Saved(time, merged));
            return true;
        } catch (RuntimeException error) {
            BridgeDiagnostics.log("ltx_cache_save_error type=" + error.getClass().getSimpleName());
            return false;
        }
    }

    static synchronized boolean rememberOwned(String code) {
        if (!ready || prefs == null) return false;
        String k = key(code);
        if (owned.contains(k)) return true;
        try {
            if (!prefs.edit().putBoolean("owned_" + k, true).commit()) return false;
            owned.add(k);
            return true;
        } catch (RuntimeException error) {
            BridgeDiagnostics.log("owned_cache_save_error type=" + error.getClass().getSimpleName());
            return false;
        }
    }

    private static Saved decode(String value) {
        String[] parts = value.split("\\|", -1);
        if (parts.length != 2 && parts.length != 3) return null;
        try {
            long time = Long.parseLong(parts[0]);
            if (time <= 0) return null;
            boolean ltx = parts.length == 2 || "1".equals(parts[1]);
            if (parts.length == 3 && !Set.of("0","1").contains(parts[1])) return null;
            Set<String> hashes = new HashSet<>();
            for (String hash : parts[parts.length - 1].split(","))
                if (hash.matches("[0-9a-f]{40}") && hashes.size() < 300) hashes.add(hash);
            return new Saved(time, new MagnetLookup.Evidence(ltx, Set.copyOf(hashes)));
        } catch (NumberFormatException error) { return null; }
    }
}
