package com.yagay.javdb115;

import java.util.List;

final class DetailObservationCheck {
    public static void main(String[] args) {
        var positive = List.of("番号：AB-123", "磁力链接 (4)", "AB-123-LTX.mkv\n1.5 GB");
        expect("AB123".equals(DetailObservation.inspect(positive, false).code()));
        expect(DetailObservation.inspect(positive, true).code() == null);
        expect(DetailObservation.inspect(List.of("AB-123", "AB-124", "Magnet links", "AB-123-LTX.mp4"), false).code() == null);
        expect(DetailObservation.inspect(List.of("AB-123", "Magnet links", "AB-124-LTX.mp4"), false).code() == null);
        expect(DetailObservation.inspect(List.of("AB-123", "Magnet links", "AB-123 LTX"), false).code() == null);
        expect(DetailObservation.inspect(List.of("AB-123", "AB-123-LTX.mp4"), false).code() == null);
        expect(DetailObservation.inspect(List.of("AB-123", "Magnet links", "https://example.invalid/AB-123-LTX.mp4"), false).code() == null);
        expect("AB123".equals(DetailObservation.inspect(List.of("AB－123", "磁力連結", "AB-123-ｌｔｘ.mp4"), false).code()));
        var structural = List.of("AB-123", "AB-123-LTX.mkv\n1.5 GB", "AB-123-other.mp4\n2 GB");
        expect("AB123".equals(DetailObservation.inspect(structural, false).code()));
        expect("confirmed_structure".equals(DetailObservation.inspect(structural, false).state()));
        expect(DetailObservation.inspect(structural, true).code() == null);
        expect(DetailObservation.inspect(List.of("AB-123", "AB-123-LTX.mkv\n1.5 GB"), false).code() == null);
        expect(DetailObservation.inspect(List.of("AB-123", "AB-123-LTX.mkv\n1.5 GB", "AB-123-LTX.mkv 1.5 GB"), false).code() == null);
        expect(DetailObservation.inspect(List.of("AB-123", "AB-124-LTX.mkv\n1.5 GB", "AB-123-other.mp4\n2 GB"), false).code() == null);
        expect(DetailObservation.inspect(List.of("AB-123", "AB-123-LTX 1.5 GB", "AB-123-other 2 GB"), false).code() == null);
        var ordinary = List.of("AB-123","AB-123-other.mp4 1 GB","AB-123-more.mp4 2 GB");
        expect("AB123".equals(DetailObservation.inspect(ordinary,false).identity()));
        expect(DetailObservation.inspect(ordinary,false).code() == null);
        expect(DetailObservation.inspect(ordinary,true).identity() == null);
        System.out.println("DetailObservation checks passed");
    }
    private static void expect(boolean ok) { if (!ok) throw new AssertionError("Unexpected detail observation"); }
}
