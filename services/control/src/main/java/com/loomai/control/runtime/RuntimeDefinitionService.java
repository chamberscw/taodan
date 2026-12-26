package com.loomai.control.runtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.SqlIn;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Loads process/form/rule definitions from the exact release pinned on an instance.
 *
 * <p>Release manifests and artifact revisions are immutable once written, so a
 * resolved snapshot is cached per (tenant, release, processKey) in a small LRU
 * map. A cache miss loads every revision of the manifest in one batched query
 * instead of one query per artifact.</p>
 */
@Service
public class RuntimeDefinitionService {
    public record Snapshot(UUID releaseId, int releaseVersion, UUID projectId, JsonNode process,
                           Map<String, JsonNode> forms, Map<String, JsonNode> rules) {}

    private static final int CACHE_LIMIT = 256;

    private final DSLContext db;
    private final ObjectMapper json;
    private final Map<CacheKey, Snapshot> cache = Collections.synchronizedMap(
            new LinkedHashMap<>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<CacheKey, Snapshot> eldest) {
                    return size() > CACHE_LIMIT;
                }
            });

    public RuntimeDefinitionService(DSLContext db, ObjectMapper json) { this.db = db; this.json = json; }

    public Snapshot load(UUID tenantId, UUID releaseId, String processKey) {
        CacheKey key = new CacheKey(tenantId, releaseId, processKey);
        Snapshot cached = cache.get(key);
        if (cached != null) return cached;
        Snapshot loaded = loadFromDb(tenantId, releaseId, processKey);
        cache.put(key, loaded);
        return loaded;
    }

    /**
     * Draft runtime fallback used only when a project has no active production
     * release. The snapshot is built from the current accepted form/rule/process
     * revisions, so runtime users can initiate tasks right after generation.
     * Draft artifacts are mutable, so this path is deliberately not cached.
     */
    public Snapshot loadDraft(UUID tenantId, UUID projectId, String processKey) {
        List<Record> rows = new ArrayList<>();
        db.fetch("""
                select a.kind, a.artifact_key, ar.content
                from control.artifact a
                join control.artifact_revision ar on ar.id = a.current_revision_id
                where a.tenant_id = ? and a.project_id = ?
                order by a.kind, a.artifact_key
                """, Ids.binary(tenantId), Ids.binary(projectId)).forEach(rows::add);
        Map<String, JsonNode> forms = new LinkedHashMap<>(), rules = new LinkedHashMap<>();
        JsonNode process = null;
        for (Record row : rows) {
            String contentJson = row.get("content", String.class);
            if (contentJson == null) continue;
            JsonNode content = parse(contentJson);
            String kind = row.get("kind", String.class), key = row.get("artifact_key", String.class);
            if ("form".equals(kind)) forms.put(key, content);
            else if ("rule".equals(kind)) rules.put(key, content);
            else if ("process".equals(kind) && processKey.equals(content.path("spec").path("processKey").asText())) process = content;
        }
        if (process == null) throw ApiException.conflict("PROCESS_DEFINITION_NOT_FOUND", "Project has no ProcessDef for " + processKey, null);
        return new Snapshot(null, 0, projectId, process, forms, rules);
    }

    private Snapshot loadFromDb(UUID tenantId, UUID releaseId, String processKey) {
        Record release = db.fetchOne("select project_id, version_no, manifest from control.release where tenant_id = ? and id = ?",
                Ids.binary(tenantId), Ids.binary(releaseId));
        if (release == null) throw ApiException.conflict("RELEASE_NOT_FOUND", "Instance release is missing", null);
        JsonNode manifest = parse(release.get("manifest", String.class));

        List<JsonNode> items = new ArrayList<>();
        List<UUID> revisionIds = new ArrayList<>();
        for (JsonNode item : manifest.path("artifacts")) {
            items.add(item);
            revisionIds.add(UUID.fromString(item.path("revisionId").asText()));
        }
        Map<UUID, String> contents = new HashMap<>();
        if (!revisionIds.isEmpty()) {
            db.fetch("select id, content from control.artifact_revision where tenant_id = ? and id in ("
                            + SqlIn.placeholders(revisionIds.size()) + ")", SqlIn.bindLeading(Ids.binary(tenantId), revisionIds))
                    .forEach(row -> contents.put(Ids.fromBytes(row.get("id", byte[].class)), row.get("content", String.class)));
        }

        Map<String, JsonNode> forms = new LinkedHashMap<>(), rules = new LinkedHashMap<>();
        JsonNode process = null;
        for (JsonNode item : items) {
            String contentJson = contents.get(UUID.fromString(item.path("revisionId").asText()));
            if (contentJson == null) continue;
            JsonNode content = parse(contentJson);
            String kind = item.path("kind").asText(), key = item.path("artifactKey").asText();
            if ("form".equals(kind)) forms.put(key, content);
            else if ("rule".equals(kind)) rules.put(key, content);
            else if ("process".equals(kind) && processKey.equals(content.path("spec").path("processKey").asText())) process = content;
        }
        if (process == null) throw ApiException.conflict("PROCESS_DEFINITION_NOT_FOUND", "Pinned release has no ProcessDef for " + processKey, null);
        return new Snapshot(releaseId, release.get("version_no", Integer.class), Ids.fromBytes(release.get("project_id", byte[].class)),
                process, forms, rules);
    }

    public JsonNode form(Snapshot snapshot, String ref) { return ref == null ? null : snapshot.forms().get(ref); }

    private JsonNode parse(String value) {
        try { return json.readTree(value); } catch (Exception e) { throw new IllegalStateException("Invalid release definition JSON", e); }
    }

    private record CacheKey(UUID tenantId, UUID releaseId, String processKey) {}
}
