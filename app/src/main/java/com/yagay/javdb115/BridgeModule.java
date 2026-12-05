package com.yagay.javdb115;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.database.ContentObserver;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.net.Uri;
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
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class BridgeModule implements IXposedHookLoadPackage {
    private static final String TARGET = "xxx.pornhub.fuck";
    private static final String FLUTTER_VIEW = "io.flutter.embedding.android.FlutterView";
    private static final Uri INDEX = Uri.parse("content://com.yagay.y115.magnetindex/snapshot");
    private static final Uri MATCH = INDEX.buildUpon().path("javdb-match").build();
    private static final Pattern CODE = Pattern.compile("(?<![A-Z0-9])(?:[A-Z]{2,10}-[0-9]{2,8}|FC2[- ]?PPV[- ]?[0-9]{5,9})(?![A-Z0-9])");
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
        XposedBridge.hookAllMethods(bridge, "updateSemantics", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                Screen screen = active;
                if (screen != null && screen.provider == param.thisObject) screen.onSemantics();
            }
        });
        XposedBridge.log("JavDB115: hook_semantics_registered");
        XposedHelpers.findAndHookMethod(Application.class, "attach", Context.class, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                Application application = (Application) param.thisObject;
                BridgeDiagnostics.attach(application);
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
    private record Cached(MagnetLookup.Evidence evidence, long expires) {}
    private static final Map<String, Cached> cache = new LinkedHashMap<>(64, .75f, true);
    private static final ScheduledExecutorService LOOKUP = Executors.newSingleThreadScheduledExecutor();
    private static final ScheduledExecutorService STORE = Executors.newSingleThreadScheduledExecutor();
    private static long nextLookupAt;
    private static boolean lookupRunning;

    private static final class Screen {
        // Screen is created from the activity lifecycle, after the main Looper exists.
        final Handler main = new Handler(Looper.getMainLooper());
        final Activity activity;
        final Class<?> flutterClass;
        final BadgeLayer layer;
        final Runnable refresh = this::refreshSafely;
        final ContentObserver observer = new ContentObserver(main) {
            @Override public void onChange(boolean selfChange) {
                owned = Set.of();
                generation++;
                BridgeDiagnostics.log("y115_index_changed");
                layer.invalidate();
                schedule(0);
            }
        };
        View flutter;
        AccessibilityNodeProvider provider;
        List<Card> cards = List.of();
        Set<String> owned = Set.of();
        Set<String> requested = Set.of();
        long matchTime;
        long generation;
        boolean matching;
        boolean touching;
        boolean closed;
        boolean reported;
        boolean registered;
        boolean screenChanging;
        long nextDiagnosticAt;
        int lastLtx = -1;
        int lastOwned = -1;
        int lastVisible = -1;
        String adapterState = "";

        Screen(Activity activity, Class<?> flutterClass) {
            this.activity = activity;
            this.flutterClass = flutterClass;
            layer = new BadgeLayer(this);
        }

        void start() {
            BridgeDiagnostics.log("screen_resumed");
            ((ViewGroup) activity.getWindow().getDecorView()).addView(layer,
                    new FrameLayout.LayoutParams(-1, -1));
            try {
                activity.getContentResolver().registerContentObserver(INDEX, false, observer);
                registered = true;
                BridgeDiagnostics.log("y115_observer_registered");
            } catch (RuntimeException ignored) {
                BridgeDiagnostics.log("y115_observer_error type=" + ignored.getClass().getSimpleName());
            }
            schedule(150);
        }

        void close() {
            BridgeDiagnostics.log("screen_paused");
            closed = true;
            main.removeCallbacks(refresh);
            if (registered) activity.getContentResolver().unregisterContentObserver(observer);
            if (layer.getParent() instanceof ViewGroup group) group.removeView(layer);
        }

        void schedule(long delay) {
            if (closed) return;
            main.removeCallbacks(refresh);
            main.postDelayed(refresh, delay);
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
            screenChanging = true;
            layer.invalidate();
            schedule(110);
        }

        private void refreshSafely() {
            try {
                refresh();
            } catch (RuntimeException | LinkageError error) {
                cards = List.of();
                layer.invalidate();
                if (!reported) {
                    reported = true;
                    BridgeDiagnostics.log("flutter_adapter_error type=" + error.getClass().getSimpleName());
                }
            }
        }

        private void refresh() {
            if (closed) return;
            if (flutter == null || !flutter.isAttachedToWindow()) {
                flutter = findView(activity.getWindow().getDecorView(), flutterClass);
                provider = null;
            }
            if (flutter == null) {
                reportAdapter("view_missing");
                schedule(600);
                return;
            }
            AccessibilityNodeProvider nextProvider = (AccessibilityNodeProvider)
                    XposedHelpers.getObjectField(flutter, "accessibilityBridge");
            if (nextProvider == null) {
                reportAdapter("bridge_missing");
                schedule(600);
                return;
            }
            if (provider != nextProvider) {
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
            scan(0, null, viewport, visited, found);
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
            cards = unambiguous;
            screenChanging = false;
            layer.invalidate();
            long now = SystemClock.elapsedRealtime();
            if (now >= nextDiagnosticAt) {
                BridgeDiagnostics.log("semantics_scan nodes=" + visited.size() + " cards=" + cards.size()
                        + " candidates=" + found.size());
                nextDiagnosticAt = now + 15000;
            }

            lookupNext(now);
            match(now);
            schedule(450);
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

        private void scan(int id, Rect parentCard, Rect viewport, Set<Integer> visited, List<Card> found) {
            if (id < 0 || id >= 65536 || visited.size() >= 240 || !visited.add(id)) return;
            AccessibilityNodeInfo node = provider.createAccessibilityNodeInfo(id);
            if (node == null) return;
            try {
                Rect bounds = new Rect();
                node.getBoundsInScreen(bounds);
                Rect candidate = parentCard;
                float dp = activity.getResources().getDisplayMetrics().density;
                if (node.isClickable() && bounds.width() >= 88 * dp && bounds.height() >= 88 * dp
                        && bounds.height() <= 400 * dp && bounds.width() <= viewport.width() * .95f
                        && viewport.contains(bounds)) candidate = bounds;
                if (candidate != null && Rect.intersects(viewport, bounds)) {
                    String label = (String.valueOf(node.getText()) + "\n" + node.getContentDescription())
                            .toUpperCase(Locale.ROOT);
                    Matcher matcher = CODE.matcher(label);
                    if (matcher.find()) {
                        String code = matcher.group().replace(' ', '-');
                        boolean ambiguous = false;
                        while (matcher.find()) {
                            if (!code.equals(matcher.group().replace(' ', '-'))) ambiguous = true;
                        }
                        if (!ambiguous) found.add(new Card(code, new Rect(candidate)));
                    }
                }
                for (int i = 0; i < node.getChildCount(); i++) {
                    long child = (long) XposedHelpers.callMethod(node, "getChildId", i);
                    scan((int) (child >> 32), candidate, viewport, visited, found);
                }
            } finally {
                node.recycle();
            }
        }

        private void lookupNext(long now) {
            if (lookupRunning || now < nextLookupAt) return;
            for (Card card : cards) {
                Cached existing = cache.get(card.code);
                if (existing != null && now < existing.expires) continue;
                lookupRunning = true;
                nextLookupAt = now + 1750;
                LOOKUP.execute(() -> {
                    long started = SystemClock.elapsedRealtime();
                    MagnetLookup.Evidence result = null;
                    BridgeDiagnostics.log("catalogue_lookup_started");
                    try {
                        result = MagnetLookup.lookup(card.code);
                        BridgeDiagnostics.log("catalogue_lookup_finished hashes=" + result.hashes().size()
                                + " ltx=" + result.ltx() + " ms=" + (SystemClock.elapsedRealtime() - started));
                    } catch (org.jsoup.HttpStatusException error) {
                        BridgeDiagnostics.log("catalogue_http_error status=" + error.getStatusCode()
                                + " ms=" + (SystemClock.elapsedRealtime() - started));
                    } catch (Exception error) {
                        BridgeDiagnostics.log("catalogue_lookup_error type=" + error.getClass().getSimpleName()
                                + " ms=" + (SystemClock.elapsedRealtime() - started));
                    }
                    MagnetLookup.Evidence evidence = result;
                    main.post(() -> {
                        long ttl = evidence == null ? 120000
                                : evidence.hashes().isEmpty() ? 600000 : 3600000;
                        cache.put(card.code, new Cached(evidence, SystemClock.elapsedRealtime() + ttl));
                        if (cache.size() > 512) cache.remove(cache.keySet().iterator().next());
                        lookupRunning = false;
                        if (active != null) active.schedule(0);
                    });
                });
                return;
            }
        }

        private void match(long now) {
            Set<String> hashes = new LinkedHashSet<>();
            for (Card card : cards) {
                Cached cached = cache.get(card.code);
                if (cached != null && cached.evidence != null && now < cached.expires)
                    hashes.addAll(cached.evidence.hashes());
            }
            if (hashes.isEmpty()) {
                owned = Set.of();
                requested = Set.of();
                return;
            }
            if (matching || (hashes.equals(requested) && now - matchTime < 15000)) return;
            if (now - matchTime >= 15000) owned = Set.of();
            if (!hashes.equals(requested)) {
                Set<String> stillVisible = new HashSet<>(owned);
                stillVisible.retainAll(hashes);
                owned = stillVisible;
            }
            matching = true;
            requested = hashes;
            long revision = generation;
            STORE.execute(() -> {
                long started = SystemClock.elapsedRealtime();
                Set<String> result = new HashSet<>();
                List<String> all = new ArrayList<>(hashes);
                int nullCursors = 0;
                BridgeDiagnostics.log("y115_match_started hashes=" + all.size());
                try {
                    for (int from = 0; from < all.size(); from += 256) {
                        String[] batch = all.subList(from, Math.min(from + 256, all.size())).toArray(new String[0]);
                        try (Cursor cursor = activity.getContentResolver().query(MATCH, null, null, batch, null)) {
                            if (cursor == null) nullCursors++;
                            else while (cursor.moveToNext()) result.add(cursor.getString(0));
                        }
                    }
                } catch (RuntimeException error) {
                    result.clear();
                    BridgeDiagnostics.log("y115_match_error type=" + error.getClass().getSimpleName());
                }
                BridgeDiagnostics.log("y115_match_finished matched=" + result.size() + " null_cursors=" + nullCursors
                        + " ms=" + (SystemClock.elapsedRealtime() - started));
                main.post(() -> {
                    matching = false;
                    matchTime = revision == generation ? SystemClock.elapsedRealtime() : 0;
                    if (!closed && revision == generation) owned = result;
                    layer.invalidate();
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
                Cached entry = cache.get(card.code);
                if (entry == null || entry.evidence == null || entry.expires <= now) continue;
                float right = card.bounds.right - origin[0] - 5 * dp;
                float top = card.bounds.top - origin[1] + 5 * dp;
                if (entry.evidence.hashes().stream().anyMatch(screen.owned::contains)) {
                    right = badge(canvas, "115", right, top, dp, 0xff2267b0);
                    owned++;
                }
                if (entry.evidence.ltx()) {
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
