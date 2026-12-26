package com.loomai.control.release;

import com.loomai.control.common.Ids;
import com.loomai.control.common.SqlIn;
import org.jooq.DSLContext;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Batched lookups shared by release preflight, notes and impact views.
 * Each method answers "latest row per id" for a whole list in a single
 * window-function query instead of one query per artifact/change set.
 */
final class ReleaseQueries {
    private ReleaseQueries() {}

    /** Latest test simulation status per TestCase artifact id; ids without a run are absent. */
    static Map<UUID, String> latestSimulationStatuses(DSLContext db, UUID tenantId, List<UUID> testCaseArtifactIds) {
        Map<UUID, String> statuses = new HashMap<>();
        if (testCaseArtifactIds.isEmpty()) return statuses;
        db.fetch("select test_case_artifact_id, status from ("
                        + "select test_case_artifact_id, status, row_number() over ("
                        + "partition by test_case_artifact_id order by created_at desc, id desc) as rn "
                        + "from control.test_simulation_run where tenant_id = ? and test_case_artifact_id in ("
                        + SqlIn.placeholders(testCaseArtifactIds.size()) + ")) ranked where rn = 1",
                SqlIn.bindLeading(Ids.binary(tenantId), testCaseArtifactIds))
                .forEach(r -> statuses.put(Ids.fromBytes(r.get("test_case_artifact_id", byte[].class)),
                        r.get("status", String.class)));
        return statuses;
    }

    /** Content of the newest revision per artifact id. */
    static Map<UUID, String> latestRevisionContents(DSLContext db, UUID tenantId, List<UUID> artifactIds) {
        Map<UUID, String> contents = new HashMap<>();
        if (artifactIds.isEmpty()) return contents;
        db.fetch("select artifact_id, content from ("
                        + "select artifact_id, content, row_number() over ("
                        + "partition by artifact_id order by revision_no desc) as rn "
                        + "from control.artifact_revision where tenant_id = ? and artifact_id in ("
                        + SqlIn.placeholders(artifactIds.size()) + ")) ranked where rn = 1",
                SqlIn.bindLeading(Ids.binary(tenantId), artifactIds))
                .forEach(r -> contents.put(Ids.fromBytes(r.get("artifact_id", byte[].class)),
                        r.get("content", String.class)));
        return contents;
    }

    /** Latest validation-run status per ChangeSet id; change sets without a run are absent. */
    static Map<UUID, String> latestValidationStatuses(DSLContext db, UUID tenantId, List<UUID> changeSetIds) {
        Map<UUID, String> statuses = new HashMap<>();
        if (changeSetIds.isEmpty()) return statuses;
        db.fetch("select change_set_id, status from ("
                        + "select change_set_id, status, row_number() over ("
                        + "partition by change_set_id order by created_at desc, id desc) as rn "
                        + "from control.validation_run where tenant_id = ? and change_set_id in ("
                        + SqlIn.placeholders(changeSetIds.size()) + ")) ranked where rn = 1",
                SqlIn.bindLeading(Ids.binary(tenantId), changeSetIds))
                .forEach(r -> statuses.put(Ids.fromBytes(r.get("change_set_id", byte[].class)),
                        r.get("status", String.class)));
        return statuses;
    }

}
