package com.yagay.javdb115;

import android.app.Application;
import android.os.SystemClock;
import android.os.Bundle;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.XC_MethodHook;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Collection;
import java.util.concurrent.Executors;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipFile;
import org.jsoup.nodes.Document;

/** Read-only diagnostic metadata; never inspect payload contents or request credentials. */
final class RuntimeProbe {
    private static volatile boolean enabled;
    private static volatile boolean webLookup;
    static boolean webLookupEnabled() { return webLookup; }
    private static final Map<String, Long> samples = new ConcurrentHashMap<>();
    private RuntimeProbe() {}

    static void start(Application app, ClassLoader loader) {
        var executor = Executors.newSingleThreadScheduledExecutor();
        executor.schedule(() -> {
            try {
                Bundle config = app.getContentResolver().call(DiagnosticsProvider.URI, "probe_config", null, null);
                enabled = config != null && config.getBoolean("enabled");
                webLookup = config != null && config.getBoolean("web_lookup");
                BridgeDiagnostics.log("catalogue_config web=" + webLookup);
                BridgeDiagnostics.log("probe_config enabled=" + enabled);
                if (!enabled) return;
                inspectApk(app);
                ModelBoundaryProbe.install(loader);
                inspect(loader, "io.flutter.embedding.android.FlutterView", "flutter_view",
                        "getAccessibilityNodeProvider", "attachToFlutterEngine", "detachFromFlutterEngine");
                inspect(loader, "io.flutter.view.AccessibilityBridge", "semantics",
                        "updateSemantics", "createAccessibilityNodeInfo");
                inspect(loader, "io.flutter.plugin.common.MethodChannel", "method_channel",
                        "invokeMethod", "setMethodCallHandler");
                inspect(loader, "io.flutter.plugin.common.BasicMessageChannel", "message_channel",
                        "send", "setMessageHandler");
                inspect(loader, "io.flutter.embedding.engine.dart.DartMessenger", "dart_messenger",
                        "send", "handleMessageFromDart");
                hook(loader, "io.flutter.plugin.common.MethodChannel", "invokeMethod", "method_out");
                hook(loader, "io.flutter.plugin.common.BasicMessageChannel", "send", "message_out");
                hook(loader, "io.flutter.embedding.engine.dart.DartMessenger", "handleMessageFromDart", "dart_in");
            } catch (RuntimeException | LinkageError error) {
                BridgeDiagnostics.log("probe_error type=" + safe(error.getClass().getSimpleName()));
            } finally { executor.shutdown(); }
        }, 300, java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    private static void inspectApk(Application app) {
        int dex = 0, libraries = 0, assets = 0, splits = 0;
        boolean flutter = false, aot = false;
        var paths = new java.util.ArrayList<String>();
        paths.add(app.getApplicationInfo().sourceDir);
        if (app.getApplicationInfo().splitSourceDirs != null) {
            splits = app.getApplicationInfo().splitSourceDirs.length;
            java.util.Collections.addAll(paths, app.getApplicationInfo().splitSourceDirs);
        }
        for (String path : paths) {
            try (ZipFile zip = new ZipFile(path)) {
                var entries = zip.entries();
                while (entries.hasMoreElements()) {
                    String name = entries.nextElement().getName();
                    if (name.matches("classes[0-9]*\\.dex")) dex++;
                    if (name.startsWith("lib/") && name.endsWith(".so")) libraries++;
                    if (name.startsWith("assets/flutter_assets/")) assets++;
                    flutter |= name.endsWith("/libflutter.so");
                    aot |= name.endsWith("/libapp.so");
                    if (name.equals("lib/arm64-v8a/libapp.so") || name.equals("lib/armeabi-v7a/libapp.so"))
                        inspectModelProfile(zip, name);
                }
            } catch (java.io.IOException | RuntimeException error) {
                BridgeDiagnostics.log("probe_apk_error type=" + safe(error.getClass().getSimpleName()));
            }
        }
        BridgeDiagnostics.log("probe_apk dex=" + dex + " libs=" + libraries + " assets=" + assets
                + " splits=" + splits + " flutter=" + flutter + " aot=" + aot);
    }

    // Fingerprint the exact supplied APK's AOT libraries, not guessed addresses.
    private static void inspectModelProfile(ZipFile zip, String name) {
        boolean arm64 = name.contains("arm64");
        String expected = arm64
                ? "dfe4022306d77c8f80eb4ca0d3e9f168032b320ec2d716382ceb68aa735ae457"
                : "60c181e22c20b753a9364428770f15215289975b7f64e6206b3a643b72790f47";
        try (var in = zip.getInputStream(zip.getEntry(name))) {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] block = new byte[32768];
            int count;
            while ((count = in.read(block)) != -1) digest.update(block, 0, count);
            boolean match = expected.equals(java.util.HexFormat.of().formatHex(digest.digest()));
            BridgeDiagnostics.log("model_profile abi=" + (arm64 ? "arm64" : "armv7")
                    + " verified=" + match + " profile=" + (match ? "jdb_1.9.43.7" : "unknown"));
        } catch (java.io.IOException | java.security.NoSuchAlgorithmException | RuntimeException error) {
            BridgeDiagnostics.log("model_profile_error type=" + error.getClass().getSimpleName());
        }
    }

    private static void inspect(ClassLoader loader, String name, String alias, String... methods) {
        try {
            Class<?> clazz = XposedHelpers.findClassIfExists(name, loader);
            if (clazz == null) {
                BridgeDiagnostics.log("probe_class owner=" + alias + " present=false");
                return;
            }
            Method[] declared = clazz.getDeclaredMethods();
            BridgeDiagnostics.log("probe_class owner=" + alias + " present=true methods=" + declared.length
                    + " fields=" + clazz.getDeclaredFields().length);
            for (Method method : declared) {
                if (!java.util.Arrays.asList(methods).contains(method.getName())) continue;
                Class<?>[] params = method.getParameterTypes();
                StringBuilder row = new StringBuilder("probe_signature owner=").append(alias)
                        .append(" method=").append(safe(method.getName())).append(" argc=").append(params.length)
                        .append(" returns=").append(safe(method.getReturnType().getSimpleName()));
                for (int i = 0; i < Math.min(5, params.length); i++)
                    row.append(" p").append(i).append('=').append(safe(params[i].getSimpleName()));
                BridgeDiagnostics.log(row.toString());
            }
        } catch (RuntimeException | LinkageError error) {
            BridgeDiagnostics.log("probe_class_error owner=" + alias + " type=" + safe(error.getClass().getSimpleName()));
        }
    }

    private static void hook(ClassLoader loader, String name, String method, String alias) {
        try {
            Class<?> clazz = XposedHelpers.findClassIfExists(name, loader);
            if (clazz == null) return;
            int count = XposedBridge.hookAllMethods(clazz, method, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (!enabled || !sample(alias, 1000)) return;
                    try { shape(alias, param.args); }
                    catch (RuntimeException | LinkageError ignored) {}
                }
            }).size();
            BridgeDiagnostics.log("probe_hook owner=" + alias + " count=" + count);
        } catch (RuntimeException | LinkageError error) {
            BridgeDiagnostics.log("probe_hook_error owner=" + alias + " type=" + safe(error.getClass().getSimpleName()));
        }
    }

    private static void shape(String alias, Object[] args) {
        StringBuilder row = new StringBuilder("probe_call owner=").append(alias).append(" argc=").append(args.length);
        for (int i = 0; i < Math.min(4, args.length); i++) {
            Object value = args[i];
            String type = value == null ? "null" : safe(value.getClass().getSimpleName());
            row.append(" p").append(i).append('=').append(type);
            // Byte counts only; do not read strings, map keys, messages, or buffer contents.
            if (value instanceof java.nio.ByteBuffer buffer)
                row.append(" n").append(i).append('=').append(buffer.remaining());
            else if (value instanceof byte[] bytes)
                row.append(" n").append(i).append('=').append(bytes.length);
        }
        BridgeDiagnostics.log(row.toString());
    }

    static void semantics(Object[] args) {
        if (enabled && sample("semantics", 1500)) {
            try { shape("semantics", args); } catch (RuntimeException | LinkageError ignored) {}
        }
    }

    static void scan(int nodes, int candidates, int groups, int cards) {
        if (enabled && sample("scan", 1000))
            BridgeDiagnostics.log("probe_scan nodes=" + nodes + " candidates=" + candidates
                    + " groups=" + groups + " cards=" + cards);
    }

    static void http(String stage, int status, String mime, int bytes, long ms, boolean redirect) {
        if (enabled) BridgeDiagnostics.log("probe_http stage=" + stage + " status=" + status
                + " mime=" + mime + " bytes=" + bytes + " ms=" + ms + " redirect=" + redirect);
    }

    // Classify redirects without logging a hostname, path, query string or credentials.
    static void redirect(String stage, String location) {
        if (!enabled) return;
        String kind = "missing";
        String origin = "unknown";
        if (location != null && !location.isBlank()) {
            try {
                java.net.URI target = java.net.URI.create("https://javdb.com/").resolve(location);
                String scheme = target.getScheme();
                String host = target.getHost();
                origin = "https".equalsIgnoreCase(scheme) && "javdb.com".equalsIgnoreCase(host)
                        ? "same_origin" : "other_origin";
                String path = target.getPath();
                path = path == null ? "" : path.toLowerCase(java.util.Locale.ROOT);
                if (path.matches(".*(?:login|sign[-_]?in|sign[-_]?up|session|auth).*")) kind = "account";
                else if (path.matches(".*(?:challenge|captcha|verify|verification|security).*")) kind = "verification";
                else if (path.matches(".*(?:limit|blocked|denied|forbidden|error).*")) kind = "restriction";
                else kind = "other";
            } catch (IllegalArgumentException error) { kind = "invalid"; }
        }
        BridgeDiagnostics.log("probe_redirect stage=" + stage + " origin=" + origin + " kind=" + kind);
    }

    static void document(String stage, Document doc) {
        if (!enabled) return;
        // Fixed structural selectors only; never export page text, HTML, titles, URLs or form values.
        int cards = doc.select(".movie-list .item, .video-list .item, a.movie-box").size();
        int forms = doc.select("form").size();
        int links = doc.select("a[href]").size();
        int scripts = doc.select("script").size();
        int inputs = doc.select("input[type=password]").size();
        boolean challenge = !doc.select("#challenge-form, #cf-challenge-running, .cf-turnstile, iframe[src*=challenges.cloudflare.com]").isEmpty();
        BridgeDiagnostics.log("probe_document stage=" + stage + " nodes=" + doc.getAllElements().size()
                + " cards=" + cards + " links=" + links + " forms=" + forms
                + " scripts=" + scripts + " password_fields=" + inputs + " challenge=" + challenge);
    }

    private static synchronized boolean sample(String key, long interval) {
        long now = SystemClock.elapsedRealtime();
        Long prior = samples.get(key);
        if (prior != null && now - prior < interval) return false;
        samples.put(key, now);
        return true;
    }

    private static String safe(String text) {
        String clean = text.replaceAll("[^A-Za-z0-9_.-]", "_");
        return clean.isEmpty() ? "unknown" : clean.substring(0, Math.min(48, clean.length()));
    }
}
