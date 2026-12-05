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
        [ "$found" = 1 ] || exit 14
        for folder in /data/adb/lspd/log.old /data/adb/lspd/log; do
          for file in "$folder"/modules*.log "$folder"/verbose*.log \
                      "$folder"/modules*.txt "$folder"/verbose*.txt; do
            [ -f "$file" ] && [ -r "$file" ] || continue
            tail -n 6000 "$file" | grep -F -e 'JavDB115:' -e 'com.yagay.javdb115'
          done
        done | tail -n 200 | cut -c 1-500
        """;

    private static final Pattern DATE = Pattern.compile(
            "^[\\[ ]*(\\d{4}-\\d{2}-\\d{2}[ T]\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?|\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?)");
    private static final Pattern EVENT = Pattern.compile(
            "^(?:[a-z][a-z_]{1,47}(?: [a-z_]{1,24}=[A-Za-z0-9_.-]{1,48}){0,10}"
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
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            if (!root.waitFor(25, TimeUnit.SECONDS)) return "读取超时，请检查 Root 授权。";
            if (root.exitValue() == 14) return "未找到可读的 LSPosed 模块日志文件。";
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

    static String summarize(String raw) {
        var rows = new LinkedHashSet<String>();
        for (String line : raw.split("\\R")) {
            int tag = line.indexOf("JavDB115:");
            String event;
            if (tag >= 0) {
                event = line.substring(tag + "JavDB115:".length()).trim();
                if (!EVENT.matcher(event).matches()) continue;
            } else if (line.contains("com.yagay.javdb115")) {
                String lower = line.toLowerCase(Locale.ROOT);
                if (lower.contains("fail") || lower.contains("error") || lower.contains("exception"))
                    event = "module_reference error_reported";
                else if (lower.contains("load"))
                    event = "module_reference loader_message";
                else continue;
            } else continue;
            Matcher time = DATE.matcher(line);
            rows.add(time.find() ? time.group(1) + " " + event : event);
        }
        return String.join("\n", rows);
    }
}
