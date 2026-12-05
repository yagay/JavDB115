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
        var embedded = MagnetLookup.extract(Jsoup.parse(
                "<a href='magnet:?xt=urn:btih:" + A + "&amp;dn=prefixLTXsuffix'>Copy</a>"));
        check(embedded.ltx());
        var catalogue = Jsoup.parse("<div class='movie-list'>"
                + "<a class='movie-box' href='/v/exact'><span class='video-title'><strong>AB－123</strong></span></a>"
                + "<a class='movie-box' href='/v/other'><span class='video-title'><strong>AB-1234</strong></span></a></div>");
        check(MagnetLookup.matchingPaths(catalogue, "ab 123").equals(Set.of("/v/exact")));
        check(MagnetLookup.matchingPaths(catalogue, "AB-999").isEmpty());
        var nested = Jsoup.parse("<div class='movie-list'><div class='item'>"
                + "<a href='/v/legacy'><img src='cover.jpg'></a>"
                + "<span class='video-title'><strong>AB-123</strong></span></div></div>");
        check(MagnetLookup.matchingPaths(nested, "AB-123").equals(Set.of("/v/legacy")));
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 301; i++) many.append("<a href='magnet:?xt=urn:btih:")
                .append(String.format("%040x", i)).append("&amp;dn=")
                .append(i == 300 ? "LTX" : "plain").append("'>Copy</a>");
        var tail = MagnetLookup.extract(Jsoup.parse(many.toString()));
        check(tail.ltx() && tail.hashes().size() == 300);
        System.out.println("MagnetLookup checks passed");
    }

    private static void check(boolean passed) {
        if (!passed) throw new AssertionError("Unexpected magnet evidence");
    }
}
