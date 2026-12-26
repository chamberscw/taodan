package com.loomai.control.governance;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.common.Ids;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * At-least-once transactional outbox dispatcher. NEW rows are locked with
 * FOR UPDATE SKIP LOCKED in one transaction; handler side effects and the
 * PUBLISHED update commit together. Failures increment attempt_count with
 * exponential backoff and move to FAILED after max-attempts.
 */
@Service
public class OutboxWorker {
    private static final Logger log = LoggerFactory.getLogger(OutboxWorker.class);
    private final DSLContext db;
    private final ObjectMapper json;
    private final List<OutboxEventHandler> handlers;
    private final TransactionTemplate tx;
    private final boolean enabled;
    private final int batchSize;
    private final int maxAttempts;

    public OutboxWorker(DSLContext db, ObjectMapper json, List<OutboxEventHandler> handlers, TransactionTemplate tx,
                        @Value("${loom.outbox.enabled:true}") boolean enabled,
                        @Value("${loom.outbox.batch-size:20}") int batchSize,
                        @Value("${loom.outbox.max-attempts:5}") int maxAttempts) {
        this.db = db; this.json = json; this.handlers = handlers; this.tx = tx; this.enabled = enabled;
        this.batchSize = Math.max(1, Math.min(batchSize, 200));
        this.maxAttempts = Math.max(1, Math.min(maxAttempts, 20));
    }

    @Scheduled(fixedDelayString = "${loom.outbox.poll-interval-ms:3000}")
    public void scheduledPoll() {
        if (!enabled) return;
        try { poll(); } catch (RuntimeException e) { log.warn("outbox poll failed: {}", e.getMessage()); }
    }

    /** Visible for an operator-triggered drain/test; scheduled calls are the production entry. */
    public int poll() {
        if (!enabled) return 0;
        List<UUID> candidates = db.fetch("select id from ops.outbox_event where status = 'NEW' and available_at <= current_timestamp(6) "
                + "and (locked_until is null or locked_until <= current_timestamp(6)) order by created_at, id limit ?", batchSize)
                .map(r -> Ids.fromBytes(r.get("id", byte[].class)));
        int processed = 0;
        for (UUID id : candidates) if (processOne(id)) processed++;
        return processed;
    }

    private boolean processOne(UUID id) {
        try {
            Boolean done = tx.execute(status -> {
                Record r = db.fetchOne("select id, tenant_id, aggregate_type, aggregate_id, event_type, payload, attempt_count "
                        + "from ops.outbox_event where id = ? and status = 'NEW' for update skip locked", Ids.binary(id));
                if (r == null) return false;
                OutboxMessage message = new OutboxMessage(id, Ids.fromBytes(r.get("tenant_id", byte[].class)),
                        r.get("aggregate_type", String.class), Ids.fromBytes(r.get("aggregate_id", byte[].class)),
                        r.get("event_type", String.class), parse(r.get("payload", String.class)), r.get("attempt_count", Integer.class));
                boolean handled = false;
                for (OutboxEventHandler handler : handlers) {
                    if (handler.supports(message.eventType())) { handler.handle(message); handled = true; }
                }
                if (!handled) log.info("outbox event {} {} has no handler; marking published", id, message.eventType());
                db.execute("update ops.outbox_event set status = 'PUBLISHED', published_at = current_timestamp(6), "
                        + "attempt_count = attempt_count + 1, last_error = null where id = ? and status = 'NEW'", Ids.binary(id));
                return true;
            });
            return Boolean.TRUE.equals(done);
        } catch (RuntimeException e) {
            log.warn("outbox event {} failed: {}", id, e.getMessage());
            try { recordFailure(id, e); } catch (RuntimeException ignored) { }
            return false;
        }
    }

    private void recordFailure(UUID id, RuntimeException e) {
        tx.executeWithoutResult(status -> {
            Record r = db.fetchOne("select attempt_count from ops.outbox_event where id = ? and status = 'NEW' for update", Ids.binary(id));
            if (r == null) return;
            int attempts = r.get("attempt_count", Integer.class);
            int delay = (int) Math.min(300, 2L * (1L << Math.min(attempts, 7)));
            String error;
            try {
                error = json.writeValueAsString(Map.of("message", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(),
                        "type", e.getClass().getSimpleName()));
            } catch (Exception ex) { error = "{\"type\":\"error\"}"; }
            db.execute("update ops.outbox_event set attempt_count = attempt_count + 1, last_error = ?, "
                            + "status = case when attempt_count + 1 >= ? then 'FAILED' else 'NEW' end, "
                            + "available_at = date_add(current_timestamp(6), interval ? second) where id = ? and status = 'NEW'",
                    error, maxAttempts, delay, Ids.binary(id));
        });
    }

    private JsonNode parse(String value) {
        try { return json.readTree(value); } catch (Exception e) { throw new IllegalStateException("outbox payload invalid JSON", e); }
    }
}
