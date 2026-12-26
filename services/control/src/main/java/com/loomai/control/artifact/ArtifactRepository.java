package com.loomai.control.artifact;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.common.Ids;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ArtifactRepository {
    private final DSLContext db;
    private final ObjectMapper json;

    public ArtifactRepository(DSLContext db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    public List<ArtifactSummary> findAll(UUID tenantId, UUID projectId) {
        return db.fetch("""
                        select a.id, a.kind, a.artifact_key, ar.revision_no, ar.digest, a.updated_at
                        from control.artifact a
                        left join control.artifact_revision ar on ar.id = a.current_revision_id
                        where a.tenant_id = ? and a.project_id = ?
                        order by a.kind, a.artifact_key
                        """, Ids.binary(tenantId), Ids.binary(projectId)).map(this::summary);
    }

    /** Current details of every artifact in a project in one query (release bundling, exports). */
    public List<ArtifactDetail> findAllDetails(UUID tenantId, UUID projectId) {
        return db.fetch("""
                        select a.id, a.project_id, a.kind, a.artifact_key, a.created_at,
                               ar.id as revision_id, ar.revision_no, ar.digest, ar.content
                        from control.artifact a
                        join control.artifact_revision ar on ar.id = a.current_revision_id
                        where a.tenant_id = ? and a.project_id = ?
                        order by a.kind, a.artifact_key
                        """, Ids.binary(tenantId), Ids.binary(projectId)).map(this::detail);
    }

    public Optional<ArtifactDetail> findDetail(UUID tenantId, UUID artifactId) {
        Record row = db.fetchOne("""
                select a.id, a.project_id, a.kind, a.artifact_key, a.created_at,
                       ar.id as revision_id, ar.revision_no, ar.digest, ar.content
                from control.artifact a
                join control.artifact_revision ar on ar.id = a.current_revision_id
                where a.tenant_id = ? and a.id = ?
                """, Ids.binary(tenantId), Ids.binary(artifactId));
        return Optional.ofNullable(row).map(this::detail);
    }

    /** Immutable revision detail by revision number, used by the history view / tests. */
    public Optional<ArtifactDetail> findRevision(UUID tenantId, UUID artifactId, int revisionNo) {
        Record row = db.fetchOne("""
                select a.id, a.project_id, a.kind, a.artifact_key, a.created_at,
                       ar.id as revision_id, ar.revision_no, ar.digest, ar.content
                from control.artifact a
                join control.artifact_revision ar on ar.artifact_id = a.id
                where a.tenant_id = ? and a.id = ? and ar.revision_no = ?
                """, Ids.binary(tenantId), Ids.binary(artifactId), revisionNo);
        return Optional.ofNullable(row).map(this::detail);
    }

    /** Resolve a current artifact by its stable key inside a project (formRef / ruleRef / viewRef). */
    public Optional<ArtifactDetail> findByKey(UUID tenantId, UUID projectId, String kind, String artifactKey) {
        Record row = db.fetchOne("""
                select a.id, a.project_id, a.kind, a.artifact_key, a.created_at,
                       ar.id as revision_id, ar.revision_no, ar.digest, ar.content
                from control.artifact a
                join control.artifact_revision ar on ar.id = a.current_revision_id
                where a.tenant_id = ? and a.project_id = ? and a.kind = ? and a.artifact_key = ?
                """, Ids.binary(tenantId), Ids.binary(projectId), kind, artifactKey);
        return Optional.ofNullable(row).map(this::detail);
    }

    /** Initial generation path: creates artifact + immutable revision 1 and moves the current pointer. */
    public ArtifactDetail createGeneratedArtifact(UUID tenantId, UUID projectId, UUID actorId, String kind,
                                                  String artifactKey, JsonNode content, String digest) {
        return createArtifact(tenantId, projectId, actorId, kind, artifactKey, content, digest, "agent");
    }

    /** Manual IR import (reference apps): revision 1 is origin=manual and not an agent generation. */
    public ArtifactDetail createManualArtifact(UUID tenantId, UUID projectId, UUID actorId, String kind,
                                               String artifactKey, JsonNode content, String digest) {
        return createArtifact(tenantId, projectId, actorId, kind, artifactKey, content, digest, "manual");
    }

    private ArtifactDetail createArtifact(UUID tenantId, UUID projectId, UUID actorId, String kind,
                                          String artifactKey, JsonNode content, String digest, String origin) {
        UUID artifactId = Ids.uuidv7();
        UUID revisionId = Ids.uuidv7();
        String contentJson;
        try {
            contentJson = json.writeValueAsString(content);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("artifact content is not serializable", e);
        }
        db.execute("insert into control.artifact "
                        + "(id, tenant_id, project_id, kind, artifact_key, current_revision_id, created_at, updated_at) "
                        + "values (?, ?, ?, ?, ?, null, current_timestamp(6), current_timestamp(6))",
                Ids.binary(artifactId), Ids.binary(tenantId), Ids.binary(projectId), kind, artifactKey);
        db.execute("insert into control.artifact_revision "
                        + "(id, tenant_id, artifact_id, revision_no, content, digest, origin, created_by, created_at) "
                        + "values (?, ?, ?, 1, ?, ?, ?, ?, current_timestamp(6))",
                Ids.binary(revisionId), Ids.binary(tenantId), Ids.binary(artifactId), contentJson, digest, origin,
                Ids.binary(actorId));
        db.execute("update control.artifact set current_revision_id = ?, updated_at = current_timestamp(6) "
                + "where tenant_id = ? and id = ?", Ids.binary(revisionId), Ids.binary(tenantId), Ids.binary(artifactId));
        return findDetail(tenantId, artifactId).orElseThrow();
    }

    private ArtifactSummary summary(Record r) {
        Integer revisionNo = r.get("revision_no", Integer.class);
        LocalDateTime updated = r.get("updated_at", LocalDateTime.class);
        return new ArtifactSummary(
                Ids.fromBytes(r.get("id", byte[].class)),
                r.get("kind", String.class),
                r.get("artifact_key", String.class),
                revisionNo,
                r.get("digest", String.class),
                updated == null ? null : updated.toInstant(ZoneOffset.UTC)
        );
    }

    private ArtifactDetail detail(Record r) {
        String content = r.get("content", String.class);
        try {
            return new ArtifactDetail(
                    Ids.fromBytes(r.get("id", byte[].class)),
                    Ids.fromBytes(r.get("project_id", byte[].class)),
                    r.get("kind", String.class),
                    r.get("artifact_key", String.class),
                    Ids.fromBytes(r.get("revision_id", byte[].class)),
                    r.get("revision_no", Integer.class),
                    r.get("digest", String.class),
                    json.readTree(content),
                    instant(r.get("created_at", LocalDateTime.class))
            );
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("artifact_revision.content is not valid JSON", e);
        }
    }

    private static java.time.Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }
}
