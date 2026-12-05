package com.yagay.javdb115;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Bounded, allowlisted shape inspection: no string values, IDs, links, or credentials. */
final class ModelShape {
    private static final String[] IDS = {"movie_id", "movieId", "id", "code", "number", "uid"};
    private static final String[] LTX = {"ltx_magnets", "ltxMagnets"};
    private static final String[] MAGNETS = {"magnets", "movie_magnets", "movieMagnets", "magnets_count",
            "magnetsCount", "first_magnets", "new_magnets"};
    private static final String[] CHILDREN = {"data", "result", "items", "movies", "movie", "list",
            "records", "results", "movie_list", "movieList", "movie_info", "movieInfo", "payload"};
    private static final int MAX_NODES = 96, MAX_DEPTH = 5, MAX_ITEMS = 12;

    interface Access {
        boolean object(Object v);
        boolean array(Object v);
        boolean has(Object v, String key);
        Object get(Object v, String key);
        int size(Object v);
        Object at(Object v, int index);
        default boolean nil(Object v) { return v == null; }
    }
    static final Access JAVA = new Access() {
        public boolean object(Object v) { return v instanceof Map<?, ?>; }
        public boolean array(Object v) { return v instanceof List<?>; }
        public boolean has(Object v, String k) { return ((Map<?, ?>) v).containsKey(k); }
        public Object get(Object v, String k) { return ((Map<?, ?>) v).get(k); }
        public int size(Object v) { return ((List<?>) v).size(); }
        public Object at(Object v, int i) { return ((List<?>) v).get(i); }
    };

    record Result(int objects, int ids, int ltx, int magnets, int paired, int kinds, boolean truncated) {
        String kind() {
            return switch (kinds) {
                case 0 -> "none"; case 1 -> "null"; case 2 -> "bool"; case 4 -> "number";
                case 8 -> "string"; case 16 -> "array"; case 32 -> "object";
                case 64 -> "other"; default -> "mixed";
            };
        }
    }

    private final Access access;
    private final IdentityHashMap<Object, Boolean> seen = new IdentityHashMap<>();
    private int nodes, objects, ids, ltx, magnets, paired, kinds;
    private boolean truncated;
    private ModelShape(Access access) { this.access = access; }

    static Result inspect(Object root, Access access) {
        ModelShape s = new ModelShape(access);
        s.visit(root, 0);
        return new Result(s.objects, s.ids, s.ltx, s.magnets, s.paired, s.kinds, s.truncated);
    }

    private int kind(Object v) {
        if (access.nil(v)) return 1;
        if (v instanceof Boolean) return 2;
        if (v instanceof Number) return 4;
        if (v instanceof CharSequence) return 8;
        if (access.array(v)) return 16;
        if (access.object(v)) return 32;
        return 64;
    }

    private void visit(Object v, int depth) {
        if (access.nil(v)) return;
        boolean object = access.object(v), array = access.array(v);
        if (!object && !array) return;
        if (depth > MAX_DEPTH || nodes >= MAX_NODES) { truncated = true; return; }
        if (seen.put(v, Boolean.TRUE) != null) return;
        nodes++;
        if (array) {
            int n = access.size(v);
            if (n > MAX_ITEMS) truncated = true;
            for (int i = 0; i < Math.min(n, MAX_ITEMS); i++) visit(access.at(v, i), depth + 1);
            return;
        }
        objects++;
        boolean hasId = false, hasLtx = false, hasMagnets = false;
        for (String k : IDS) if (access.has(v, k)) hasId = true;
        for (String k : LTX) if (access.has(v, k)) {
            hasLtx = true;
            kinds |= kind(access.get(v, k)); // only type, never value or contents
        }
        for (String k : MAGNETS) if (access.has(v, k)) hasMagnets = true;
        if (hasId) ids++;
        if (hasLtx) ltx++;
        if (hasMagnets) magnets++;
        if (hasId && hasLtx) paired++;
        for (String k : CHILDREN) if (access.has(v, k)) visit(access.get(v, k), depth + 1);
    }
}
