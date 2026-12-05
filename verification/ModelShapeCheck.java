package com.yagay.javdb115;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class ModelShapeCheck {
    public static void main(String[] args) {
        var a = ModelShape.inspect(Map.of("data", Map.of("movies", List.of(
                Map.of("movie_id", "test-1", "ltx_magnets", true, "magnets_count", 4),
                Map.of("movie_id", "test-2", "ltx_magnets", List.of("example"))))), ModelShape.JAVA);
        check(a.ids() == 2 && a.ltx() == 2 && a.paired() == 2 && a.magnets() == 1 && a.kind().equals("mixed"));
        var b = ModelShape.inspect(Map.of("credentials", Map.of("ltx_magnets", true)), ModelShape.JAVA);
        check(b.ltx() == 0 && b.paired() == 0);
        var c = ModelShape.inspect(Map.of("ltx_magnets", false), ModelShape.JAVA);
        check(c.ltx() == 1 && c.paired() == 0 && c.kind().equals("bool"));
        var d = new HashMap<String, Object>();
        d.put("data", d);
        check(ModelShape.inspect(d, ModelShape.JAVA).objects() == 1);
        var many = new ArrayList<Object>();
        for (int i=0; i<200; i++) many.add(Map.of("id", i, "ltx_magnets", i));
        var e = ModelShape.inspect(many, ModelShape.JAVA);
        check(e.truncated() && e.objects() <= 12);
        System.out.println("ModelShape checks passed");
    }
    private static void check(boolean ok) { if (!ok) throw new AssertionError("Unexpected shape"); }
}
