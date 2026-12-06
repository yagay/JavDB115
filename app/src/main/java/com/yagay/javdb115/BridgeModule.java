package com.yagay.javdb115;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.ClipboardManager;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;
import android.widget.FrameLayout;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.text.Normalizer;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class BridgeModule implements IXposedHookLoadPackage {
    private static final String TARGET = "xxx.pornhub.fuck";
    private static final String FLUTTER_VIEW = "io.flutter.embedding.android.FlutterView";
    private static final Pattern CODE = Pattern.compile("(?<![A-Z0-9])(?:FC2[- ]?PPV[- ]?[0-9]{5,9}|[A-Z]{2,10}-[0-9]{2,8})(?![A-Z0-9])");
    private static Screen active;

    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam load) {
        if (!TARGET.equals(load.packageName) || !TARGET.equals(load.processName)) return;
        XposedBridge.log("JavDB115: hook_entry sdk=" + android.os.Build.VERSION.SDK_INT);
        try {
            installHooks(load.classLoader);
        } catch (RuntimeException | LinkageError error) {
            XposedBridge.log("JavDB115: hook_install_failed type=" + error.getClass().getName());
            XposedBridge.log(error);
        }
    }

    private void installHooks(ClassLoader loader) {
        Class<?> flutterView = XposedHelpers.findClassIfExists(FLUTTER_VIEW, loader);
        Class<?> bridge = XposedHelpers.findClassIfExists("io.flutter.view.AccessibilityBridge", loader);
        if (flutterView == null || bridge == null) {
            XposedBridge.log("JavDB115: Flutter embedding classes unavailable");
            return;
        }

        XposedHelpers.findAndHookMethod(Activity.class, "dispatchTouchEvent", MotionEvent.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                Screen screen = active;
                MotionEvent event = (MotionEvent) param.args[0];
                if (screen != null && param.thisObject == screen.activity) screen.onTouch(event);
            }
        });
        XposedBridge.log("JavDB115: hook_touch_registered");
        // Observe only the official app's explicit magnet copy/open action, not clipboard reads.
        XposedHelpers.findAndHookMethod(ClipboardManager.class, "setPrimaryClip", ClipData.class, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (param.hasThrowable() || active == null || !(param.args[0] instanceof ClipData clip) ||
                        clip.getItemCount() != 1) return;
                CharSequence text = clip.getItemAt(0).getText();
                if (text != null) active.captureAction(text.toString());
            }
        });
        XposedHelpers.findAndHookMethod(Activity.class, "startActivityForResult", Intent.class, int.class, Bundle.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (active == null || param.thisObject != active.activity || !(param.args[0] instanceof Intent intent)
                        || !Intent.ACTION_VIEW.equals(intent.getAction())) return;
                active.captureAction(intent.getDataString());
            }
        });
        XposedBridge.log("JavDB115: detail_action_hooks_registered");
        XposedBridge.hookAllMethods(bridge, "updateSemantics", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                Screen screen = active;
                if (screen != null && screen.provider == param.thisObject) {
                    RuntimeProbe.semantics(param.args);
                    screen.onSemantics();
                }
            }
        });
        XposedBridge.log("JavDB115: hook_semantics_registered");
        XposedHelpers.findAndHookMethod(Application.class, "attach", Context.class, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                Application application = (Application) param.thisObject;
                BridgeDiagnostics.attach(application);
                RuntimeProbe.start(application, loader);
                Handler ui = new Handler(Looper.getMainLooper());
                LtxCache.initialize(application, () -> ui.post(() -> {
                    if (active != null) {
                        active.layer.invalidate();
                        active.schedule(0);
                    }
                }));
                String startup = "module_loaded sdk=" + android.os.Build.VERSION.SDK_INT;
                XposedBridge.log("JavDB115: " + startup);
                BridgeDiagnostics.log(startup);
                try {
                    long version = application.getPackageManager().getPackageInfo(TARGET, 0).getLongVersionCode();
                    BridgeDiagnostics.log("target_app version_code=" + version);
                } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
                    BridgeDiagnostics.log("target_version_unavailable");
                }
                application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
                    @Override public void onActivityResumed(Activity activity) {
                        if (active != null) active.close();
                        active = new Screen(activity, flutterView);
                        active.start();
                    }
                    @Override public void onActivityPaused(Activity activity) {
                        if (active != null && active.activity == activity) {
                            active.close();
                            active = null;
                        }
                    }
                    @Override public void onActivityCreated(Activity a, Bundle b) {}
                    @Override public void onActivityStarted(Activity a) {}
                    @Override public void onActivityStopped(Activity a) {}
                    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
                    @Override public void onActivityDestroyed(Activity a) {}
                });
            }
        });
        XposedBridge.log("JavDB115: hook_attach_registered");
    }

    private record Card(String code, Rect bounds) {}
    private static final ScheduledExecutorService STORE = Executors.newSingleThreadScheduledExecutor();
    private static final ScheduledExecutorService LOCAL_MARKS = Executors.newSingleThreadScheduledExecutor();
    private static final Set<String> savingMarks = new HashSet<>();

    private static final class Screen {
        // Screen is created from the activity lifecycle, after the main Looper exists.
        final Handler main = new Handler(Looper.getMainLooper());
        final Activity activity;
        final Class<?> flutterClass;
        final BadgeLayer layer;
        final Runnable refresh = this::refreshSafely;
        long refreshDue = Long.MAX_VALUE;
        View flutter;
        AccessibilityNodeProvider provider;
        List<Card> cards = List.of();
        volatile String detailCode;
        Set<String> requested = Set.of();
        String requestedCode;
        boolean matching;
        boolean touching;
        boolean closed;
        boolean reported;
        boolean screenChanging;
        long nextDiagnosticAt;
        int lastLtx = -1;
        int lastOwned = -1;
        int lastVisible = -1;
        int lastScanned = -1;
        String lastCoverage = "";
        String adapterState = "";
        String detailCandidate;
        long detailCandidateAt;
        String lastDetailDiagnostic = "";

        Screen(Activity activity, Class<?> flutterClass) {
            this.activity = activity;
            this.flutterClass = flutterClass;
            layer = new BadgeLayer(this);
        }

        void start() {
            BridgeDiagnostics.log("screen_resumed");
            ((ViewGroup) activity.getWindow().getDecorView()).addView(layer,
                    new FrameLayout.LayoutParams(-1, -1));
            BridgeDiagnostics.log("y115_transport mode=detail_only");
            BridgeDiagnostics.log("resource_policy list_network=false permanent=true");
            schedule(150);
        }

        void close() {
            BridgeDiagnostics.log("screen_paused");
            closed = true;
            detailCode = null;
            main.removeCallbacks(refresh);
            if (layer.getParent() instanceof ViewGroup group) group.removeView(layer);
        }

        void schedule(long delay) {
            if (closed) return;
            long due = SystemClock.uptimeMillis() + delay;
            if (due >= refreshDue) return;
            main.removeCallbacks(refresh);
            refreshDue = due;
            main.postAtTime(refresh, due);
        }

        void onTouch(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                touching = true;
                layer.invalidate();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                touching = false;
                onSemantics();
            }
        }

        void onSemantics() {
            if (Looper.myLooper() != main.getLooper()) {
                main.post(this::onSemantics);
                return;
            }
            screenChanging = true;
            // Do not indefinitely postpone refresh during a stream of semantics events.
            schedule(40);
        }

        private void refreshSafely() {
            refreshDue = Long.MAX_VALUE;
            try {
                refresh();
            } catch (RuntimeException | LinkageError error) {
                cards = List.of();
                screenChanging = false;
                layer.invalidate();
                schedule(600);
                if (!reported) {
                    reported = true;
                    BridgeDiagnostics.log("flutter_adapter_error type=" + error.getClass().getSimpleName());
                }
            }
        }

        private void refresh() {
            if (closed) return;
            if (flutter == null || !flutter.isAttachedToWindow()) {
                clearDetail();
                flutter = findView(activity.getWindow().getDecorView(), flutterClass);
                provider = null;
            }
            if (flutter == null) {
                reportAdapter("view_missing");
                cards = List.of();
                layer.invalidate();
                schedule(600);
                return;
            }
            AccessibilityNodeProvider nextProvider = (AccessibilityNodeProvider)
                    XposedHelpers.getObjectField(flutter, "accessibilityBridge");
            if (nextProvider == null) {
                reportAdapter("bridge_missing");
                cards = List.of();
                layer.invalidate();
                schedule(600);
                return;
            }
            if (provider != nextProvider) {
                clearDetail();
                provider = nextProvider;
                Object channel = XposedHelpers.getObjectField(provider, "accessibilityChannel");
                XposedHelpers.callMethod(channel, "onAndroidAccessibilityEnabled");
                reportAdapter("semantics_enabled");
            }

            Rect viewport = new Rect();
            if (!flutter.getGlobalVisibleRect(viewport) || touching) {
                schedule(350);
                return;
            }
            // Node bounds use screen coordinates; getGlobalVisibleRect uses the root's coordinates.
            int[] offset = new int[2];
            flutter.getRootView().getLocationOnScreen(offset);
            viewport.offset(offset[0], offset[1]);
            List<Card> found = new ArrayList<>();
            Set<Integer> visited = new HashSet<>();
            Set<String> visibleLabels = new LinkedHashSet<>();
            scan(0, null, viewport, visited, found, visibleLabels);
            Map<Rect, Set<String>> grouped = new LinkedHashMap<>();
            for (Card card : found) {
                grouped.computeIfAbsent(card.bounds, ignored -> new LinkedHashSet<>()).add(card.code);
            }
            List<Card> unambiguous = new ArrayList<>();
            for (Map.Entry<Rect, Set<String>> entry : grouped.entrySet()) {
                if (entry.getValue().size() == 1)
                    unambiguous.add(new Card(entry.getValue().iterator().next(), entry.getKey()));
                if (unambiguous.size() == 24) break;
            }
            RuntimeProbe.scan(visited.size(), found.size(), grouped.size(), unambiguous.size());
            cards = unambiguous;
            screenChanging = false;
            layer.invalidate();
            long now = SystemClock.elapsedRealtime();
            if (now >= nextDiagnosticAt || lastScanned != cards.size()) {
                lastScanned = cards.size();
                BridgeDiagnostics.log("semantics_scan nodes=" + visited.size() + " cards=" + cards.size()
                        + " candidates=" + found.size());
                nextDiagnosticAt = now + 15000;
            }

            observeDetail(visibleLabels, now);
            reportCoverage(now);
            schedule(cards.isEmpty() ? 180 : 350);
        }

        private void clearDetail() {
            detailCandidate = null;
            detailCode = null;
            requestedCode = null;
            requested = Set.of();
        }

        private void observeDetail(Set<String> labels, long now) {
            DetailObservation.Result result = DetailObservation.inspect(new ArrayList<>(labels), !cards.isEmpty());
            ModelBoundaryProbe.phase(!cards.isEmpty() ? "list" : result.identity() != null ? "detail" : "unknown", now);
            String summary = "state=" + result.state() + " labels=" + labels.size()
                    + " headers=" + result.headers() + " sections=" + result.sections()
                    + " rows=" + result.rows() + " ltx_rows=" + result.ltxRows()
                    + " matched_rows=" + result.matchedRows() + " matched_ltx=" + result.matchedLtx();
            if (!summary.equals(lastDetailDiagnostic)) {
                lastDetailDiagnostic = summary;
                BridgeDiagnostics.log("detail_observation " + summary);
            }
            String code = result.identity();
            if (code == null || !LtxCache.isReady()) { clearDetail(); return; }
            if (!code.equals(detailCandidate)) {
                clearDetail();
                detailCandidate = code;
                detailCandidateAt = now;
                return;
            }
            if (now - detailCandidateAt < 120) return;
            detailCode = code;
            if (result.code() != null && !LtxCache.contains(code) && savingMarks.add(code)) {
                LOCAL_MARKS.execute(() -> {
                    boolean saved = LtxCache.rememberMark(code);
                    BridgeDiagnostics.log("detail_mark_saved success=" + saved);
                    main.post(() -> {
                        savingMarks.remove(code);
                        if (active != null) { active.layer.invalidate(); active.schedule(0); }
                    });
                });
            }
            // Only consume already visible, standalone magnet URIs on this verified detail.
            for (String label : labels) {
                MagnetLookup.Evidence evidence = MagnetLookup.fromDetailUri(label.trim());
                if (evidence != null) persistDetailEvidence(code,evidence);
            }
            matchDetail(code);
        }

        void captureAction(String uri) {
            if (uri == null || !uri.regionMatches(true,0,"magnet:?",0,8)) return;
            if (Looper.myLooper() != main.getLooper()) return;
            String code = detailCode;
            if (closed || screenChanging || code == null || !cards.isEmpty()) return;
            MagnetLookup.Evidence evidence = MagnetLookup.fromDetailUri(uri.trim());
            if (evidence == null) return;
            BridgeDiagnostics.log("detail_action_hash source=host hashes=" + evidence.hashes().size());
            persistDetailEvidence(code,evidence);
        }

        private void persistDetailEvidence(String code, MagnetLookup.Evidence evidence) {
            MagnetLookup.Evidence known = LtxCache.knownEvidence(code);
            if (known != null && known.hashes().containsAll(evidence.hashes()) && (!evidence.ltx() || known.ltx())) return;
            String key = code + ":" + String.join(",",evidence.hashes()) + ":" + evidence.ltx();
            if (!savingMarks.add(key)) return;
            LOCAL_MARKS.execute(() -> {
                boolean saved = LtxCache.remember(code,evidence);
                BridgeDiagnostics.log("detail_hash_saved success=" + saved);
                main.post(() -> {
                    savingMarks.remove(key);
                    if (active != null) { active.layer.invalidate(); active.schedule(0); }
                });
            });
        }

        private void reportCoverage(long now) {
            int ltx = 0, owned = 0;
            Set<String> codes = new HashSet<>();
            for (Card item : cards) {
                if (!codes.add(item.code)) continue;
                if (LtxCache.contains(item.code)) ltx++;
                if (LtxCache.owns(item.code)) owned++;
            }
            String coverage = "visible=" + codes.size() + " positive=" + ltx
                    + " owned=" + owned + " web=false";
            if (!coverage.equals(lastCoverage)) {
                lastCoverage = coverage;
                BridgeDiagnostics.log("catalogue_coverage " + coverage);
            }
        }

        private void reportAdapter(String state) {
            if (!state.equals(adapterState)) {
                adapterState = state;
                BridgeDiagnostics.log("flutter_adapter state=" + state);
            }
        }

        void reportBadges(int visible, int ltx, int owned) {
            if (lastVisible == visible && lastLtx == ltx && lastOwned == owned) return;
            lastVisible = visible;
            lastLtx = ltx;
            lastOwned = owned;
            BridgeDiagnostics.log("badges_drawn visible=" + visible + " ltx=" + ltx + " owned=" + owned);
        }

        private void scan(int id, Rect parentCard, Rect viewport, Set<Integer> visited, List<Card> found,
                          Set<String> visibleLabels) {
            if (id < 0 || id >= 65536 || visited.size() >= 600 || !visited.add(id)) return;
            AccessibilityNodeInfo node = provider.createAccessibilityNodeInfo(id);
            if (node == null) return;
            try {
                Rect bounds = new Rect();
                node.getBoundsInScreen(bounds);
                if (node.isVisibleToUser() && !node.isPassword() && !node.isEditable()
                        && Rect.intersects(viewport, bounds) && visibleLabels.size() < 600) {
                    addVisibleLabel(visibleLabels, node.getText());
                    addVisibleLabel(visibleLabels, node.getContentDescription());
                }
                Rect candidate = parentCard;
                float dp = activity.getResources().getDisplayMetrics().density;
                if (node.isClickable() && bounds.width() >= 88 * dp && bounds.height() >= 88 * dp
                        && bounds.height() <= 400 * dp && bounds.width() <= viewport.width() * .95f
                        && Rect.intersects(viewport, bounds)) candidate = bounds;
                if (candidate != null && Rect.intersects(viewport, bounds)) {
                    String label = Normalizer.normalize(
                            String.valueOf(node.getText()) + "\n" + node.getContentDescription(),
                            Normalizer.Form.NFKC).toUpperCase(Locale.ROOT)
                            .replaceAll("[\\u2010-\\u2015\\u2212]", "-");
                    Matcher matcher = CODE.matcher(label);
                    if (matcher.find()) {
                        String code = matcher.group().replace(' ', '-');
                        boolean ambiguous = false;
                        while (matcher.find()) {
                            if (!MagnetLookup.canonicalCode(code).equals(MagnetLookup.canonicalCode(matcher.group()))) ambiguous = true;
                        }
                        if (!ambiguous) found.add(new Card(code, new Rect(candidate)));
                    }
                }
                for (int i = 0; i < node.getChildCount(); i++) {
                    long child = (long) XposedHelpers.callMethod(node, "getChildId", i);
                    scan((int) (child >> 32), candidate, viewport, visited, found, visibleLabels);
                }
            } finally {
                node.recycle();
            }
        }

        private static void addVisibleLabel(Set<String> labels, CharSequence value) {
            if (value != null && value.length() > 0 && value.length() <= 2048) labels.add(value.toString());
        }

        private void matchDetail(String code) {
            if (matching || LtxCache.owns(code)) return;
            MagnetLookup.Evidence evidence = LtxCache.knownEvidence(code);
            if (evidence == null || evidence.hashes().isEmpty()) return;
            Set<String> hashes = evidence.hashes();
            if (code.equals(requestedCode) && requested.containsAll(hashes)) return;
            requestedCode = code;
            requested = Set.copyOf(hashes);
            matching = true;
            STORE.execute(() -> {
                String status = "ready";
                Set<String> matches = new HashSet<>();
                try {
                    if (!code.equals(detailCode)) status = "detail_left";
                    else {
                        List<String> all = new ArrayList<>(hashes);
                        for (int from = 0; from < all.size(); from += 256) {
                            if (!code.equals(detailCode)) { status = "detail_left"; break; }
                            ArrayList<String> batch = new ArrayList<>(all.subList(from, Math.min(from+256,all.size())));
                            Bundle input = new Bundle();
                            input.putStringArrayList("hashes",batch);
                            Bundle reply = activity.getContentResolver().call(DiagnosticsProvider.URI,"match",null,input);
                            if (reply == null) { status = "bridge_unavailable"; break; }
                            status = reply.getString("status","protocol_error");
                            if (!"ready".equals(status)) break;
                            ArrayList<String> result = reply.getStringArrayList("matches");
                            if (result == null || !batch.containsAll(result)) { status = "protocol_error"; break; }
                            matches.addAll(result);
                        }
                    }
                } catch (RuntimeException error) { status = "bridge_error"; }
                boolean saved = "ready".equals(status) && !matches.isEmpty() && LtxCache.rememberOwned(code);
                BridgeDiagnostics.log("y115_detail_match status=" + status + " matched=" + matches.size() + " saved=" + saved);
                main.post(() -> {
                    matching = false;
                    if (!closed) { layer.invalidate(); schedule(0); }
                });
            });
        }
    }

    private static View findView(View view, Class<?> type) {
        if (type.isInstance(view)) return view;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = findView(group.getChildAt(i), type);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static final class BadgeLayer extends View {
        private final Screen screen;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int[] origin = new int[2];

        BadgeLayer(Screen screen) {
            super(screen.activity);
            this.screen = screen;
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onDraw(Canvas canvas) {
            if (screen.touching || screen.screenChanging) return;
            getLocationOnScreen(origin);
            float dp = getResources().getDisplayMetrics().density;
            long now = SystemClock.elapsedRealtime();
            int ltx = 0;
            int owned = 0;
            for (Card card : screen.cards) {
                boolean ltxKnown = LtxCache.contains(card.code);
                boolean ownedKnown = LtxCache.owns(card.code);
                if (!ltxKnown && !ownedKnown) continue;
                float right = card.bounds.right - origin[0] - 5 * dp;
                float top = card.bounds.top - origin[1] + 5 * dp;
                if (ownedKnown) {
                    right = badge(canvas, "115", right, top, dp, 0xff2267b0);
                    owned++;
                }
                if (ltxKnown) {
                    badge(canvas, "LTX", right, top, dp, 0xff9d571a);
                    ltx++;
                }
            }
            screen.reportBadges(screen.cards.size(), ltx, owned);
        }

        private float badge(Canvas canvas, String label, float right, float top, float dp, int colour) {
            paint.setTextSize(11 * dp);
            float width = paint.measureText(label) + 11 * dp;
            float left = right - width;
            paint.setColor(colour);
            canvas.drawRoundRect(left, top, right, top + 19 * dp, 4 * dp, 4 * dp, paint);
            paint.setColor(Color.WHITE);
            canvas.drawText(label, left + 5.5f * dp, top + 13.5f * dp, paint);
            return left - 4 * dp;
        }
    }
}
