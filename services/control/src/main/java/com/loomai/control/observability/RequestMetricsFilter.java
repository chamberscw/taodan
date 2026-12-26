package com.loomai.control.observability;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/** In-process request counters and latency for the observability overview (survives until restart). */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
public class RequestMetricsFilter extends OncePerRequestFilter {
    private final LongAdder total = new LongAdder(), serverErrors = new LongAdder(), clientErrors = new LongAdder(), nanos = new LongAdder();
    private final ConcurrentHashMap<String, Stat> routes = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer, LongAdder> status = new ConcurrentHashMap<>();
    private final long startedAt = System.currentTimeMillis();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        long start = System.nanoTime();
        try { chain.doFilter(request, response); }
        finally {
            long elapsed = System.nanoTime() - start; int code = response.getStatus(); String key = normalize(request.getMethod(), request.getRequestURI());
            total.increment(); nanos.add(elapsed); if (code >= 500) serverErrors.increment(); else if (code >= 400) clientErrors.increment();
            status.computeIfAbsent(code, k -> new LongAdder()).increment();
            routes.computeIfAbsent(key, k -> new Stat()).record(code, elapsed);
        }
    }

    public Snapshot snapshot() {
        return new Snapshot(startedAt, total.sum(), serverErrors.sum(), clientErrors.sum(), nanos.sum(),
                status.entrySet().stream().collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, e -> e.getValue().sum())),
                routes.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue().count, a.getValue().count)).limit(20)
                        .map(e -> new RouteView(e.getKey(), e.getValue().count, e.getValue().serverErrors, e.getValue().avgMs(), e.getValue().maxMs())).toList());
    }
    private static String normalize(String method, String path) {
        String normalized = path.replaceAll("[0-9a-fA-F]{8}-[0-9a-fA-F-]{27,}", "{id}");
        return method + " " + normalized;
    }
    public record Snapshot(long startedAt, long total, long serverErrors, long clientErrors, long totalNanos,
                           Map<Integer, Long> statusCounts, java.util.List<RouteView> topRoutes) {}
    public record RouteView(String route, long requests, long serverErrors, double avgMs, double maxMs) {}
    private static final class Stat {
        long count, serverErrors; long maxNanos; final LongAdder nanos = new LongAdder();
        synchronized void record(int code, long elapsed) { count++; if (code >= 500) serverErrors++; nanos.add(elapsed); if (elapsed > maxNanos) maxNanos = elapsed; }
        double avgMs() { return count == 0 ? 0 : nanos.sum() / 1_000_000.0 / count; }
        double maxMs() { return maxNanos / 1_000_000.0; }
    }
}
