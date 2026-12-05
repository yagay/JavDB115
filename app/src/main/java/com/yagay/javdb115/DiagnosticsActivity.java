package com.yagay.javdb115;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

public final class DiagnosticsActivity extends Activity {
    private static final int EXPORT = 104;
    private static final String STOP_JAVDB = "am force-stop --user current " + DiagnosticsProvider.TARGET;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private Button restart;
    private TextView preview;
    private TextView status;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(16 * getResources().getDisplayMetrics().density);
        layout.setOnApplyWindowInsetsListener((view, insets) -> {
            var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(padding + bars.left, padding + bars.top, padding + bars.right, padding + bars.bottom);
            return insets;
        });

        TextView title = new TextView(this);
        title.setText("JavDB 115 诊断日志");
        title.setTextSize(22);
        layout.addView(title);

        Switch capture = new Switch(this);
        capture.setText("记录运行日志");
        capture.setChecked(DiagnosticsStore.enabled(this));
        capture.setOnCheckedChangeListener((button, enabled) -> {
            DiagnosticsStore.setEnabled(this, enabled);
            status.setText(enabled ? "已开启日志记录" : "已暂停日志记录");
        });
        layout.addView(capture);
        Switch deep = new Switch(this);
        deep.setText("深度运行诊断（重启 JavDB 后生效）");
        deep.setChecked(DiagnosticsStore.deepEnabled(this));
        deep.setOnCheckedChangeListener((button, enabled) -> {
            DiagnosticsStore.setDeepEnabled(this, enabled);
            status.setText("请一键重启 JavDB 以应用诊断设置");
        });
        layout.addView(deep);
        Switch web = new Switch(this);
        web.setText("自动公开网页补查（默认关闭，重启生效）");
        web.setChecked(DiagnosticsStore.webLookupEnabled(this));
        web.setOnCheckedChangeListener((button, enabled) -> {
            DiagnosticsStore.setWebLookupEnabled(this, enabled);
            status.setText("请一键重启 JavDB 以应用查询设置");
        });
        layout.addView(web);
        restart = button(layout, "一键重启 JavDB", this::restartJavDb);
        button(layout, "刷新", this::refresh);
        button(layout, "读 LSPosed 日志", this::readLsposedLogs);
        button(layout, "导出完整日志", this::chooseDestination);
        button(layout, "清空日志", this::confirmClear);

        status = new TextView(this);
        status.setAccessibilityLiveRegion(TextView.ACCESSIBILITY_LIVE_REGION_POLITE);
        layout.addView(status);
        preview = new TextView(this);
        preview.setTextIsSelectable(true);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(preview);
        layout.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(layout);
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override protected void onDestroy() {
        io.shutdown();
        super.onDestroy();
    }

    private Button button(LinearLayout parent, String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(view -> action.run());
        parent.addView(button);
        return button;
    }

    private void restartJavDb() {
        Intent launcher = getPackageManager().getLaunchIntentForPackage(DiagnosticsProvider.TARGET);
        if (launcher == null) {
            status.setText("未找到官方 JavDB 的启动入口");
            return;
        }
        restart.setEnabled(false);
        status.setText("正在重启 JavDB，若出现提示请授予 Root 权限");
        io.execute(() -> {
            String failure = stopJavDb();
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                restart.setEnabled(true);
                if (failure != null) {
                    status.setText(failure);
                    return;
                }
                try {
                    startActivity(launcher);
                    status.setText("已重启 JavDB");
                } catch (ActivityNotFoundException | SecurityException error) {
                    status.setText("已停止 JavDB，但系统未能重新打开，请从桌面打开");
                }
            });
        });
    }

    private static String stopJavDb() {
        Process root = null;
        try {
            root = new ProcessBuilder("su", "-c", STOP_JAVDB)
                    .redirectErrorStream(true).start();
            if (!root.waitFor(30, TimeUnit.SECONDS)) return "重启超时，请检查 Root 授权后重试";
            return root.exitValue() == 0 ? null : "无法停止 JavDB，请检查 Root 授权";
        } catch (IOException error) {
            return "无法启动 Root 服务，请检查 KernelSU 是否已授权";
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return "重启已中断";
        } finally {
            if (root != null) root.destroyForcibly();
        }
    }

    private void refresh() {
        io.execute(() -> {
            try {
                String all = DiagnosticsStore.snapshot(this);
                String recent = all.substring(Math.max(0, all.length() - 16000));
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    preview.setText(recent.isEmpty() ? "暂无日志。开启记录后，在 LSPosed 启用插件并打开官方 JavDB。" : recent);
                });
            } catch (IOException error) {
                message("读取日志失败");
            }
        });
    }

    private void readLsposedLogs() {
        status.setText("正在读取 LSPosed 日志，若出现提示请授予 Root 权限");
        io.execute(() -> {
            String logs = LsposedLogReader.read(this);
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                preview.setText(logs);
                status.setText("LSPosed 读取结果");
            });
        });
    }

    private void chooseDestination() {
        String date = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TITLE, "JavDB115-diagnostics-" + date + ".txt");
        startActivityForResult(intent, EXPORT);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != EXPORT || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri destination = data.getData();
        status.setText("正在导出并读取 LSPosed 日志");
        io.execute(() -> {
            String lsposed = LsposedLogReader.read(this);
            try (OutputStream out = getContentResolver().openOutputStream(destination, "wt")) {
                if (out == null) throw new IOException();
                String content = "JavDB115 " + getPackageManager().getPackageInfo(getPackageName(), 0).versionName
                        + "\nAndroid API " + Build.VERSION.SDK_INT + "\n\n" + DiagnosticsStore.snapshot(this)
                        + "\n--- LSPosed ---\n" + lsposed + "\n";
                out.write(content.getBytes(StandardCharsets.UTF_8));
                message("日志已导出");
            } catch (Exception error) {
                message("导出失败，请检查保存位置");
            }
        });
    }

    private void confirmClear() {
        new AlertDialog.Builder(this).setMessage("清空已保存的诊断日志？")
                .setNegativeButton("取消", null).setPositiveButton("清空", (dialog, which) -> io.execute(() -> {
                    try {
                        DiagnosticsStore.clear(this);
                        runOnUiThread(() -> {
                            if (isDestroyed()) return;
                            status.setText("日志已清空");
                            refresh();
                        });
                    } catch (IOException error) {
                        message("清空失败");
                    }
                })).show();
    }

    private void message(String text) {
        runOnUiThread(() -> {
            if (!isDestroyed()) status.setText(text);
        });
    }
}
