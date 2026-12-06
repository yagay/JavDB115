package com.yagay.javdb115;

import android.os.SystemClock;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import org.json.JSONArray;
import org.json.JSONObject;

/** Read-only observations at already decoded Flutter Java codec boundaries. */
final class ModelBoundaryProbe {
    private static volatile boolean enabled;
    private static volatile String phase = "unknown";
    private static final java.util.concurrent.atomic.AtomicLong calls = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong hits = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong inspected = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong lastLog = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong lastNegative = new java.util.concurrent.atomic.AtomicLong();

    private static final ModelShape.Access ACCESS = new ModelShape.Access() {
        public boolean object(Object v) { return v instanceof JSONObject || ModelShape.JAVA.object(v); }
        public boolean array(Object v) { return v instanceof JSONArray || ModelShape.JAVA.array(v); }
        public boolean has(Object v, String key) { return v instanceof JSONObject j ? j.has(key) : ModelShape.JAVA.has(v, key); }
        public Object get(Object v, String key) { return v instanceof JSONObject j ? j.opt(key) : ModelShape.JAVA.get(v, key); }
        public int size(Object v) { return v instanceof JSONArray j ? j.length() : ModelShape.JAVA.size(v); }
        public Object at(Object v, int i) { return v instanceof JSONArray j ? j.opt(i) : ModelShape.JAVA.at(v, i); }
        public boolean nil(Object v) { return v == null || v == JSONObject.NULL; }
    };
    private ModelBoundaryProbe() {}

    static void install(ClassLoader loader) {
        enabled = true;
        for (String codec : new String[]{"Standard", "JSON"}) {
            String alias = codec.toLowerCase(java.util.Locale.ROOT);
            hook(loader, codec + "MethodCodec", "decodeMethodCall", alias + "_call", true, true);
            hook(loader, codec + "MethodCodec", "decodeEnvelope", alias + "_reply", true, false);
            hook(loader, codec + "MessageCodec", "decodeMessage", alias + "_message", true, false);
            hook(loader, codec + "MethodCodec", "encodeMethodCall", alias + "_out_call", false, true);
            hook(loader, codec + "MessageCodec", "encodeMessage", alias + "_out_message", false, false);
        }
    }

    private static void hook(ClassLoader loader, String type, String name, String alias,
                             boolean after, boolean methodCall) {
        try {
            Class<?> owner = XposedHelpers.findClassIfExists("io.flutter.plugin.common." + type, loader);
            if (owner == null) { BridgeDiagnostics.log("model_hook source=" + alias + " count=0"); return; }
            int n = XposedBridge.hookAllMethods(owner, name, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (!after && param.args.length > 0) observe(alias, param.args[0], methodCall);
                }
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (after && !param.hasThrowable()) observe(alias, param.getResult(), methodCall);
                }
            }).size();
            BridgeDiagnostics.log("model_hook source=" + alias + " count=" + n);
        } catch (RuntimeException | LinkageError error) {
            BridgeDiagnostics.log("model_hook_error source=" + alias + " type=" + error.getClass().getSimpleName());
        }
    }

    private static void observe(String source, Object root, boolean methodCall) {
        if (!enabled || !"detail".equals(phase)) return;
        calls.incrementAndGet();
        try {
            if (methodCall && root != null && root.getClass().getName().equals("io.flutter.plugin.common.MethodCall"))
                root = XposedHelpers.getObjectField(root, "arguments");
            if (!ACCESS.object(root) && !ACCESS.array(root)) return;
            inspected.incrementAndGet();
            ModelShape.Result s = ModelShape.inspect(root, ACCESS);
            if (s.ltx() > 0 || s.magnets() > 0) {
                hits.incrementAndGet();
                long now = SystemClock.elapsedRealtime();
                long last = lastLog.get();
                if (now - last < 500 || !lastLog.compareAndSet(last, now)) return;
            } else {
                long now = SystemClock.elapsedRealtime();
                long last = lastNegative.get();
                if (now - last < 3000 || !lastNegative.compareAndSet(last, now)) return;
            }
            BridgeDiagnostics.log("model_shape phase=" + phase + " source=" + source
                    + " objects=" + s.objects() + " ids=" + s.ids() + " ltx=" + s.ltx()
                    + " magnets=" + s.magnets() + " paired=" + s.paired()
                    + " kind=" + s.kind() + " truncated=" + s.truncated());
        } catch (RuntimeException | LinkageError ignored) {
            // No exceptions may propagate into the official app.
        }
    }

    private static long lastSummary;
    static synchronized void phase(String next, long now) {
        if (!enabled) return;
        boolean changed = !next.equals(phase);
        if (!changed && now - lastSummary < 5000) return;
        BridgeDiagnostics.log("model_summary phase=" + phase + " calls=" + calls.getAndSet(0)
                + " inspected=" + inspected.getAndSet(0) + " hits=" + hits.getAndSet(0));
        phase = next;
        lastSummary = now;
    }
}
