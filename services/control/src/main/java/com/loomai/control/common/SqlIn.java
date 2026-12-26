package com.loomai.control.common;

import java.util.List;
import java.util.UUID;

/** Small helpers for hand-written SQL with dynamic IN lists. */
public final class SqlIn {
    private SqlIn() {}

    /** Returns "?,?,?" for the given positive count, e.g. placeholders(3) -> "?,?,?". */
    public static String placeholders(int count) {
        if (count <= 0) throw new IllegalArgumentException("count must be positive");
        return "?,".repeat(count - 1) + "?";
    }

    /**
     * Bindings for "where tenant_id = ? and id in (?,?,...)" style queries:
     * the leading binding (typically {@code Ids.binary(tenantId)}) followed by
     * the binary form of every id.
     */
    public static Object[] bindLeading(Object leading, List<UUID> ids) {
        Object[] args = new Object[ids.size() + 1];
        args[0] = leading;
        for (int i = 0; i < ids.size(); i++) args[i + 1] = Ids.binary(ids.get(i));
        return args;
    }
}
