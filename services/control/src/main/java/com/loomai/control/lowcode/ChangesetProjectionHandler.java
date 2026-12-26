package com.loomai.control.lowcode;

import com.loomai.control.common.Ids;
import com.loomai.control.governance.OutboxEventHandler;
import com.loomai.control.governance.OutboxMessage;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/** Consumes changeset.applied and rebuilds lowcode.* for every accepted revision in that changeset. */
@Component
public class ChangesetProjectionHandler implements OutboxEventHandler {
    private final DSLContext db;
    private final LowcodeProjector projector;
    public ChangesetProjectionHandler(DSLContext db, LowcodeProjector projector) { this.db = db; this.projector = projector; }

    @Override public boolean supports(String eventType) { return "changeset.applied".equals(eventType); }

    @Override public void handle(OutboxMessage message) {
        List<UUID> revisions = db.fetch("select id from control.artifact_revision where tenant_id = ? and source_change_set_id = ? "
                        + "order by artifact_id, revision_no", Ids.binary(message.tenantId()), Ids.binary(message.aggregateId()))
                .map(r -> Ids.fromBytes(r.get("id", byte[].class)));
        for (UUID revision : revisions) projector.projectRevision(message.tenantId(), revision);
    }
}
