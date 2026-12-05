package com.yagay.javdb115;

import java.text.Normalizer;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Classifies only text already exposed by the visible detail UI. No network or private data. */
final class DetailObservation {
    private static final String ID = "(?:FC2[- ]?PPV[- ]?[0-9]{5,9}|[A-Z]{2,10}-[0-9]{2,8})";
    private static final Pattern CODE = Pattern.compile("(?<![A-Z0-9])" + ID + "(?![A-Z0-9])");
    private static final Pattern HEADER = Pattern.compile("^(?:(?:番号|番號|編號|编号|識別碼|识别码|CODE|ID|NUMBER)\\s*[:：]?\\s*)?(" + ID + ")$");
    private static final Pattern SECTION = Pattern.compile("^(?:磁力(?:链接|連結|鏈接|連接|连接|列表|資源|资源)?|磁鏈|磁链|MAGNET(?:\\s+LINKS?)?)(?:\\s*[:：]?\\s*[（(]?\\d+[）)]?)?\\s*[:：]?$");
    private static final Pattern SIZE = Pattern.compile("(?<![A-Z0-9])\\d+(?:[.,]\\d+)?\\s*(?:[KMGT]I?B)(?![A-Z])");
    private static final Pattern FILE = Pattern.compile("\\.(?:MP4|MKV|AVI|MOV|WMV|TS|TORRENT)(?![A-Z0-9])");
    private static final Pattern NAME = Pattern.compile("^(?:文件名|檔名|档名|FILE\\s*NAME|磁力名称|磁力名稱)\\s*[:：]");
    record Result(String code, int headers, int sections, int rows, int ltxRows, String state) {}

    private DetailObservation() {}

    static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toUpperCase(Locale.ROOT)
                .replaceAll("[\\u2010-\\u2015\\u2212]", "-");
    }

    static String key(String code) { return normalize(code).replaceAll("[\\s_-]+", ""); }

    static Result inspect(List<String> labels, boolean listVisible) {
        Set<String> ids = new LinkedHashSet<>();
        Set<String> ltxIds = new LinkedHashSet<>();
        int sections = 0, rows = 0, ltxRows = 0;
        for (String raw : labels) {
            if (raw == null || raw.length() > 2048) continue;
            String normalized = normalize(raw);
            // Ignore URLs, not even their visible text is needed for this feature.
            if (normalized.contains("://") || normalized.contains("MAGNET:?") || normalized.contains("ED2K:")) continue;
            for (String part : normalized.split("\\R")) {
                String line = part.trim();
                var header = HEADER.matcher(line);
                if (header.matches()) ids.add(key(header.group(1)));
                if (SECTION.matcher(line).matches()) sections++;
            }
            // Require a file-like row with its own ID; a title containing LTX is not enough.
            if (!SIZE.matcher(normalized).find() && !FILE.matcher(normalized).find()
                    && !NAME.matcher(normalized).find()) continue;
            rows++;
            if (!normalized.contains("LTX")) continue;
            ltxRows++;
            var match = CODE.matcher(normalized);
            Set<String> rowIds = new LinkedHashSet<>();
            while (match.find()) rowIds.add(key(match.group()));
            if (rowIds.size() == 1) ltxIds.add(rowIds.iterator().next());
        }
        String code = null;
        String state;
        if (listVisible) state = "list";
        else if (sections == 0) state = "section_missing";
        else if (ids.size() != 1) state = ids.isEmpty() ? "header_missing" : "header_ambiguous";
        else if (!ltxIds.contains(ids.iterator().next())) state = "no_confirmed_row";
        else { code = ids.iterator().next(); state = "confirmed"; }
        return new Result(code, ids.size(), sections, rows, ltxRows, state);
    }
}
