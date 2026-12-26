package com.loomai.control.requirement;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.common.Ids;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ClarificationRepository {
    private static final String COLS = "id, requirement_id, code, question, impact_score, options_json, reason, "
            + "round_no, status, answer, assumption, answered_by, answered_at, created_at";
    private final DSLContext db;
    private final ObjectMapper json;

    public ClarificationRepository(DSLContext db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    public List<Clarification> findByRequirement(UUID tenantId, UUID requirementId) {
        return db.fetch("select " + COLS + " from control.requirement_clarification "
                        + "where tenant_id = ? and requirement_id = ? "
                        + "order by impact_score desc, created_at, id",
                Ids.binary(tenantId), Ids.binary(requirementId)).map(this::map);
    }

    public Optional<Clarification> findById(UUID tenantId, UUID clarificationId) {
        Record row = db.fetchOne("select " + COLS + " from control.requirement_clarification "
                + "where tenant_id = ? and id = ?", Ids.binary(tenantId), Ids.binary(clarificationId));
        return Optional.ofNullable(row).map(this::map);
    }

    public void insert(UUID id, UUID tenantId, UUID requirementId, String code, String question,
                       int impactScore, List<String> options, String reason, int roundNo) {
        db.execute("insert into control.requirement_clarification "
                        + "(id, tenant_id, requirement_id, code, question, impact_score, options_json, reason, "
                        + "round_no, status, created_at) "
                        + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, 'open', current_timestamp(6))",
                Ids.binary(id), Ids.binary(tenantId), Ids.binary(requirementId), code, question,
                impactScore, jsonString(options), reason, roundNo);
    }

    public void resolve(UUID tenantId, UUID clarificationId, String status, String answer,
                        String assumption, UUID actorId) {
        db.execute("update control.requirement_clarification "
                        + "set status = ?, answer = ?, assumption = ?, answered_by = ?, "
                        + "answered_at = current_timestamp(6) where tenant_id = ? and id = ?",
                status, answer, assumption, Ids.binary(actorId), Ids.binary(tenantId),
                Ids.binary(clarificationId));
    }

    private Clarification map(Record row) {
        List<String> options = List.of();
        String rawOptions = row.get("options_json", String.class);
        if (rawOptions != null) {
            try {
                options = json.readValue(rawOptions, new TypeReference<List<String>>() {});
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("requirement_clarification.options_json is invalid", e);
            }
        }
        byte[] answeredBy = row.get("answered_by", byte[].class);
        return new Clarification(
                Ids.fromBytes(row.get("id", byte[].class)),
                Ids.fromBytes(row.get("requirement_id", byte[].class)),
                row.get("code", String.class),
                row.get("question", String.class),
                row.get("impact_score", Integer.class),
                options,
                row.get("reason", String.class),
                row.get("round_no", Integer.class),
                row.get("status", String.class),
                row.get("answer", String.class),
                row.get("assumption", String.class),
                answeredBy == null ? null : Ids.fromBytes(answeredBy),
                instant(row.get("answered_at", LocalDateTime.class)),
                instant(row.get("created_at", LocalDateTime.class))
        );
    }

    private String jsonString(List<String> options) {
        if (options == null) return null;
        try {
            return json.writeValueAsString(options);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("clarification options are not serializable", e);
        }
    }

    private static Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }
}
