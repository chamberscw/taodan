package com.loomai.control.common;

import java.util.List;

/** v1 list envelope. This walking slice always returns nextCursor=null. */
public record PageResponse<T>(List<T> items, String nextCursor) {
    public static <T> PageResponse<T> of(List<T> items) {
        return new PageResponse<>(items, null);
    }
}
