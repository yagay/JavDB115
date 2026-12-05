package com.yagay.javdb115;

import android.app.Application;
import android.os.Bundle;
import de.robv.android.xposed.XposedBridge;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

final class BridgeDiagnostics {
    private static final ScheduledExecutorService WORKER = Executors.newSingleThreadScheduledExecutor();
    private static final ArrayDeque<String> PENDING = new ArrayDeque<>();
    private static Application app;
    private static boolean scheduled;

    private BridgeDiagnostics() {}

    static synchronized void attach(Application application) {
        // The framework registers its application context after Application.attach returns.
        app = application;
        schedule();
    }

    static synchronized void log(String event) {
        if (PENDING.size() == 128) PENDING.removeFirst();
        PENDING.addLast(event);
        schedule();
    }

    private static void schedule() {
        if (scheduled || app == null || PENDING.isEmpty()) return;
        scheduled = true;
        WORKER.schedule(BridgeDiagnostics::flush, 400, TimeUnit.MILLISECONDS);
    }

    private static void flush() {
        Application context;
        ArrayList<String> events = new ArrayList<>();
        synchronized (BridgeDiagnostics.class) {
            context = app;
            while (!PENDING.isEmpty() && events.size() < DiagnosticsProvider.BATCH_SIZE)
                events.add(PENDING.removeFirst());
        }
        try {
            Bundle input = new Bundle();
            input.putStringArrayList("events", events);
            Bundle result = context.getContentResolver().call(DiagnosticsProvider.URI, "append", null, input);
            if (result == null) throw new IllegalStateException("Diagnostics provider unavailable");
            int rejected = result.getInt("rejected");
            if (rejected > 0) XposedBridge.log("JavDB115: diagnostic_events_rejected count=" + rejected);
        } catch (RuntimeException error) {
            XposedBridge.log("JavDB115: diagnostic export unavailable: " + error.getClass().getSimpleName());
            XposedBridge.log(error);
            for (String event : events) XposedBridge.log("JavDB115: " + event);
        } finally {
            synchronized (BridgeDiagnostics.class) {
                scheduled = false;
                schedule();
            }
        }
    }
}
