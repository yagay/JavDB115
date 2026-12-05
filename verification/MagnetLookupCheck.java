package com.yagay.javdb115;

import org.jsoup.Jsoup;
import java.util.Set;

final class MagnetLookupCheck {
    private static final String A = "0000000000000000000000000000000000000000";
    private static final String B = "1111111111111111111111111111111111111111";

    public static void main(String[] args) {
        var both = MagnetLookup.extract(Jsoup.parse(
                "<a href='magnet:?xt=urn:btih:" + A + "&amp;dn=Video-%EF%BC%AC%EF%BC%B4%EF%BC%B8.mp4'>Copy</a>"
                + "<a data-magnet='magnet:?xt=urn:btih:" + B + "'>Generic</a>"));
        check(both.ltx() && both.hashes().equals(Set.of(A, B)));

        var ordinary = MagnetLookup.extract(Jsoup.parse(
                "<a href='magnet:?xt=urn:btih:" + A + "&amp;tr=https://tracker.invalid/LTX'>Copy</a>"
                + "<a href='ed2k://example/LTX'>LTX</a>"));
        check(!ordinary.ltx() && ordinary.hashes().equals(Set.of(A)));
        check(A.equals(MagnetLookup.normalizeHash("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA")));
        check(MagnetLookup.normalizeHash("ZZ").isEmpty());
        System.out.println("MagnetLookup checks passed");
    }

    private static void check(boolean passed) {
        if (!passed) throw new AssertionError("Unexpected magnet evidence");
    }
}
