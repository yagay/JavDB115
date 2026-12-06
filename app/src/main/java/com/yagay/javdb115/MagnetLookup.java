package com.yagay.javdb115;

import java.io.IOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

final class MagnetLookup {
    private static final String SITE = "https://javdb.com";
    private static final Pattern PATH = Pattern.compile("/v/[A-Za-z0-9_-]{1,80}");
    private static final Pattern LTX = Pattern.compile("LTX", Pattern.CASE_INSENSITIVE);
    private static final Pattern HEX = Pattern.compile("[a-f0-9]{40}");
    private static final String ATTRIBUTES = "a[href], [data-magnet], [data-magnet-url], [data-clipboard-text]";

    record Evidence(boolean ltx, Set<String> hashes) {}

    private static volatile String pauseReason;
    private MagnetLookup() {}

    static String pauseReason() { return pauseReason; }

    private static synchronized void pause(String reason) {
        if (pauseReason == null) {
            pauseReason = reason;
            BridgeDiagnostics.log("catalogue_paused reason=" + reason);
        }
    }

    static final class IncompleteLookup extends IOException {
        final String reason;
        IncompleteLookup(String reason) { super(reason); this.reason = reason; }
    }

    // Normalize only separators, width and case; never accept a partial identifier.
    static String canonicalCode(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toUpperCase(Locale.ROOT)
                .replaceAll("[\\s_\\-\\u2010-\\u2015\\u2212]+", "");
    }

    static Set<String> matchingPaths(Document search, String code) {
        Set<String> exact = new LinkedHashSet<>();
        Set<String> normalized = new LinkedHashSet<>();
        String wanted = canonicalCode(code);
        if (wanted.isEmpty()) return exact;
        // Restore the card-first traversal that worked on the installed client in 0.2.8.
        for (Element card : search.select(".movie-list .item, .video-list .item, a.movie-box")) {
            Element label = card.selectFirst(".video-title strong, .uid");
            Element link = card.is("a[href]") ? card : card.selectFirst("a[href]");
            if (label == null || link == null) continue;
            String path = link.attr("href").trim();
            if (!PATH.matcher(path).matches()) continue;
            String candidate = label.text().trim();
            if (code.equalsIgnoreCase(candidate)) exact.add(path);
            if (wanted.equals(canonicalCode(candidate))) normalized.add(path);
        }
        return exact.isEmpty() ? normalized : exact;
    }

    static Evidence extract(Document detail) {
        boolean ltx = false;
        Set<String> hashes = new LinkedHashSet<>();
        for (Element anchor : detail.select(ATTRIBUTES)) {
            String uri = anchorUri(anchor);
            if (uri.isEmpty()) continue;
            String hash = "";
            String name = "";
            boolean conflictingHash = false;
            for (String part : uri.substring(8).split("&")) {
                int equals = part.indexOf('=');
                if (equals < 0) continue;
                String value;
                try {
                    value = URLDecoder.decode(part.substring(equals + 1), "UTF-8");
                } catch (IOException | IllegalArgumentException ignored) {
                    continue;
                }
                String key = part.substring(0, equals);
                if (key.equalsIgnoreCase("dn")) name = value;
                if (key.equalsIgnoreCase("xt") && value.regionMatches(true, 0, "urn:btih:", 0, 9)) {
                    String candidate = normalizeHash(value.substring(9));
                    if (!hash.isEmpty() && !hash.equals(candidate)) conflictingHash = true;
                    hash = candidate;
                }
            }
            if (hash.isEmpty() || conflictingHash) continue;
            // Limit the exported hash set, not the number of names examined.
            if (hashes.size() < 300) hashes.add(hash);
            Element row = anchor.closest("tr, .item, .panel-block, li");
            Element filename = row == null ? null : row.selectFirst(
                    ".torrent-name, .torrent-title, .magnet-name, .file-name, .filename");
            // Only inherit a row label when every link in the row refers to this same URI.
            boolean singleMagnetRow = row != null && row.select(ATTRIBUTES).stream().allMatch(element -> {
                for (String attribute : new String[]{"href", "data-magnet", "data-magnet-url", "data-clipboard-text"}) {
                    String target = element.attr(attribute).trim();
                    if (target.regionMatches(true, 0, "ed2k:", 0, 5)) return false;
                    if (target.regionMatches(true, 0, "magnet:", 0, 7) && !target.equals(uri))
                        return false;
                }
                return true;
            });
            ltx |= marked(name) || marked(anchor.attr("data-filename")) || marked(anchor.attr("data-torrent-name"))
                    || markedLabel(anchor.attr("title")) || markedLabel(anchor.text())
                    || (singleMagnetRow && filename != null && marked(filename.text()));
        }
        return new Evidence(ltx, Set.copyOf(hashes));
    }

    private static String anchorUri(Element anchor) {
        for (String key : new String[]{"href", "data-magnet", "data-magnet-url", "data-clipboard-text"}) {
            String value = anchor.attr(key).trim();
            if (value.regionMatches(true, 0, "magnet:?", 0, 8)) return value;
        }
        return "";
    }

    private static boolean marked(String value) {
        return LTX.matcher(Normalizer.normalize(value, Normalizer.Form.NFKC)).find();
    }

    private static boolean markedLabel(String text) {
        return !text.regionMatches(true, 0, "magnet:", 0, 7) && marked(text);
    }

    /** Parse only an exact magnet URI already exposed by the host detail page.
     * Reject ambiguous hashes and avoid treating tracker text as a filename. */
    static Evidence fromDetailUri(String uri) {
        if (uri == null || uri.length() > 16384 || !uri.regionMatches(true,0,"magnet:?",0,8)
                || uri.indexOf('\n') >= 0 || uri.indexOf('\r') >= 0) return null;
        String hash = "";
        boolean ltx = false;
        for (String part : uri.substring(8).split("&")) {
            int equals = part.indexOf('=');
            if (equals < 0) continue;
            String value;
            try { value = URLDecoder.decode(part.substring(equals+1), "UTF-8"); }
            catch (IOException | IllegalArgumentException error) { return null; }
            String key = part.substring(0,equals);
            if (key.equalsIgnoreCase("dn")) ltx |= marked(value);
            if (key.equalsIgnoreCase("xt") && value.regionMatches(true,0,"urn:btih:",0,9)) {
                String next = normalizeHash(value.substring(9));
                if (next.isEmpty() || (!hash.isEmpty() && !hash.equals(next))) return null;
                hash = next;
            }
        }
        return hash.isEmpty() ? null : new Evidence(ltx,Set.of(hash));
    }

    static String normalizeHash(String value) {
        String hash = value.toLowerCase(Locale.ROOT);
        if (HEX.matcher(hash).matches()) return hash;
        if (!hash.matches("[a-z2-7]{32}")) return "";
        int buffer = 0;
        int bits = 0;
        StringBuilder hex = new StringBuilder(40);
        for (char digit : hash.toCharArray()) {
            buffer = (buffer << 5) | "abcdefghijklmnopqrstuvwxyz234567".indexOf(digit);
            bits += 5;
            if (bits >= 8) {
                bits -= 8;
                int octet = (buffer >> bits) & 255;
                hex.append(Character.forDigit(octet >> 4, 16)).append(Character.forDigit(octet & 15, 16));
            }
        }
        return hex.toString();
    }
}
