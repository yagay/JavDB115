package com.yagay.javdb115;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class LsposedLogReader {
    private static final String COMMAND = """
        if [ "$(id -u)" != 0 ]; then exit 13; fi
        found=0
        for folder in /data/adb/lspd/log /data/adb/lspd/log.old; do
          for file in "$folder"/modules*.log "$folder"/verbose*.log \
                      "$folder"/modules*.txt "$folder"/verbose*.txt; do
            [ -f "$file" ] && [ -r "$file" ] || continue
            found=1
          done
        done
        {
        if [ "$found" = 1 ]; then echo 'source=lsposed_files available'; else echo 'source=lsposed_files unavailable'; fi
        for folder in /data/adb/lspd/log.old /data/adb/lspd/log; do
          for file in "$folder"/modules*.log "$folder"/verbose*.log \
                      "$folder"/modules*.txt "$folder"/verbose*.txt; do
            [ -f "$file" ] && [ -r "$file" ] || continue
            tail -n 6000 "$file" | grep -F -A 16 -e 'JavDB115:' -e 'com.yagay.javdb115'
          done
        done | tail -n 350 | cut -c 1-800
        echo 'source=logcat'
        logcat -d -t 4000 -v threadtime -b main -b system -b crash 2>/dev/null \
          | grep -F -A 16 -e 'JavDB115:' -e 'com.yagay.javdb115' \
          | tail -n 220 | cut -c 1-800
        }
        """;

    private static final Pattern DATE = Pattern.compile(
            "^[\\[ ]*(\\d{4}-\\d{2}-\\d{2}[ T]\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?|\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?)");
    private static final Pattern EVENT = Pattern.compile(
            "^(?:[a-z][a-z0-9_]{1,47}(?: [a-z0-9_]{1,24}=[A-Za-z0-9_.-]{1,48}){0,10}"
            + "|Flutter embedding classes unavailable"
            + "|diagnostic export unavailable: [A-Za-z0-9_$]{1,48})$");

    private LsposedLogReader() {}

    static String read(Context context) {
        File capture = null;
        Process root = null;
        try {
            capture = File.createTempFile("lsposed-", ".txt", context.getCacheDir());
            root = new ProcessBuilder("su", "-c", COMMAND)
                    .redirectOutput(capture)
                    .redirectError(new File("/dev/null")).start();
            if (!root.waitFor(25, TimeUnit.SECONDS)) return "读取超时，请检查 Root 授权。";
            if (root.exitValue() != 0) return "无法读取 LSPosed 日志，请检查 Root 授权。";

            String raw = new String(Files.readAllBytes(capture.toPath()), StandardCharsets.UTF_8);
            String events = summarize(raw);
            return events.isEmpty() ? "已读取 LSPosed 日志，未找到 JavDB115 相关事件。" : events;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return "读取已中断。";
        } catch (IOException | RuntimeException error) {
            return "读取 LSPosed 日志失败：" + error.getClass().getSimpleName();
        } finally {
            if (root != null) root.destroyForcibly();
            if (capture != null) capture.delete();
        }
    }

    private static final Pattern LOGCAT_PREFIX = Pattern.compile(
            "^\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d+\\s+\\d+\\s+\\d+\\s+[VDIWEFA]\\s+[^:]+:\\s*");
    private static final Pattern FILE_PREFIX = Pattern.compile("^\\[[^\\]]{1,150}\\]\\s*");
    private static final Pattern STACK = Pattern.compile(
            "^(?:at\\s+[\\w.$<>]+\\([^)]*\\)|Caused by:.*|Suppressed:.*|\\.\\.\\. \\d+ more|"
            + "[\\w.$]*(?:Exception|Error)(?::.*)?)(?:\\s.*)?$");
    private static final Pattern SENSITIVE = Pattern.compile(
            "(?i)(?:https?://|magnet:\\?|content://|file://)\\S+|/(?:data|storage|sdcard|mnt)/\\S+"
            + "|\\b(?:authorization|cookie|token|password|session)\\s*[:=]\\s*[^\\s,;]+"
            + "|\\b[0-9a-f]{32,}\\b");

    static String summarize(String raw) {
        var rows = new LinkedHashSet<String>();
        int continuation = 0;
        boolean related = false;
        for (String line : raw.split("\\R")) {
            if (line.startsWith("source=")) {
                rows.add(line);
                continuation = 0;
                continue;
            }
            int tag = line.indexOf("JavDB115:");
            String message = LOGCAT_PREFIX.matcher(line).replaceFirst("");
            message = FILE_PREFIX.matcher(message).replaceFirst("").trim();
            String event;
            if (tag >= 0) {
                event = line.substring(tag + "JavDB115:".length()).trim();
                if (!EVENT.matcher(event).matches()
                        && !event.startsWith("hook_") && !STACK.matcher(event).matches()) continue;
                related = true;
                continuation = 16;
            } else if (line.contains("com.yagay.javdb115")) {
                String lower = line.toLowerCase(Locale.ROOT);
                if (!lower.contains("load") && !lower.contains("fail") && !lower.contains("error")
                        && !lower.contains("exception") && !STACK.matcher(message).matches()) continue;
                event = message;
                related = true;
                continuation = 16;
            } else if (continuation > 0 && STACK.matcher(message).matches()) {
                event = message;
                continuation--;
            } else {
                continuation = 0;
                continue;
            }
            Matcher time = DATE.matcher(line);
            String sanitized = SENSITIVE.matcher(event).replaceAll("[redacted]");
            rows.add(time.find() ? time.group(1) + " " + sanitized : sanitized);
        }
        if (!related) rows.add("未找到 JavDB115 的加载、异常或运行事件。");
        return String.join("\n", rows);
    }
}
