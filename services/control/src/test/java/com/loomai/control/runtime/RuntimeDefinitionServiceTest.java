package com.loomai.control.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.common.Ids;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.Result;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RuntimeDefinitionServiceTest {
    private static final UUID TENANT = UUID.fromString("019b0000-0000-7000-8000-000000000001");
    private static final UUID PROJECT = UUID.fromString("019b1000-0000-7000-8000-000000000001");
    private static final UUID RELEASE = UUID.fromString("019b2000-0000-7000-8000-000000000001");
    private static final UUID FORM_REV = UUID.fromString("019b3000-0000-7000-8000-000000000001");
    private static final UUID PROCESS_REV = UUID.fromString("019b3000-0000-7000-8000-000000000002");

    @Test
    @SuppressWarnings("unchecked")
    void loadsAllManifestRevisionsInOneQueryAndCachesTheSnapshot() {
        DSLContext db = mock(DSLContext.class);
        RuntimeDefinitionService service = new RuntimeDefinitionService(db, new ObjectMapper());

        Record release = mock(Record.class);
        when(release.get("manifest", String.class)).thenReturn("{\"artifacts\":["
                + "{\"kind\":\"form\",\"artifactKey\":\"leave.form\",\"revisionId\":\"" + FORM_REV + "\"},"
                + "{\"kind\":\"process\",\"artifactKey\":\"leave.process\",\"revisionId\":\"" + PROCESS_REV + "\"}]}");
        when(release.get("version_no", Integer.class)).thenReturn(3);
        when(release.get("project_id", byte[].class)).thenReturn(Ids.binary(PROJECT));
        when(db.fetchOne(anyString(), any(Object[].class))).thenReturn(release);

        Result<Record> revisions = mock(Result.class);
        doAnswer(invocation -> {
            java.util.function.Consumer<Record> consumer = invocation.getArgument(0);
            consumer.accept(revision(FORM_REV, "{\"spec\":{\"title\":\"请假表单\"}}"));
            consumer.accept(revision(PROCESS_REV, "{\"spec\":{\"processKey\":\"leave\"}}"));
            return null;
        }).when(revisions).forEach(any());
        when(db.fetch(anyString(), any(Object[].class))).thenReturn(revisions);

        RuntimeDefinitionService.Snapshot first = service.load(TENANT, RELEASE, "leave");
        RuntimeDefinitionService.Snapshot second = service.load(TENANT, RELEASE, "leave");

        assertThat(first.releaseVersion()).isEqualTo(3);
        assertThat(first.projectId()).isEqualTo(PROJECT);
        assertThat(first.forms()).containsKey("leave.form");
        assertThat(first.process().path("spec").path("processKey").asText()).isEqualTo("leave");
        assertThat(second).isSameAs(first);
        verify(db, times(1)).fetch(anyString(), any(Object[].class));
        verify(db, times(1)).fetchOne(anyString(), any(Object[].class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void draftSnapshotLoadsCurrentFormAndProcessRevisionsWithoutRelease() {
        DSLContext db = mock(DSLContext.class);
        RuntimeDefinitionService service = new RuntimeDefinitionService(db, new ObjectMapper());

        Result<Record> rows = mock(Result.class);
        doAnswer(invocation -> {
            java.util.function.Consumer<Record> consumer = invocation.getArgument(0);
            consumer.accept(draftRow("form", "form.expense.purchase", "{\"spec\":{\"title\":\"采购付款申请\"}}"));
            consumer.accept(draftRow("process", "process.expense.purchase", "{\"spec\":{\"processKey\":\"expense.purchase\"}}"));
            return null;
        }).when(rows).forEach(any());
        when(db.fetch(anyString(), any(Object[].class))).thenReturn(rows);

        RuntimeDefinitionService.Snapshot snapshot = service.loadDraft(TENANT, PROJECT, "expense.purchase");

        assertThat(snapshot.releaseId()).isNull();
        assertThat(snapshot.releaseVersion()).isZero();
        assertThat(snapshot.projectId()).isEqualTo(PROJECT);
        assertThat(snapshot.forms()).containsKey("form.expense.purchase");
        assertThat(snapshot.process().path("spec").path("processKey").asText()).isEqualTo("expense.purchase");
    }

    private static Record revision(UUID id, String content) {
        Record row = mock(Record.class);
        when(row.get("id", byte[].class)).thenReturn(Ids.binary(id));
        when(row.get("content", String.class)).thenReturn(content);
        return row;
    }

    private static Record draftRow(String kind, String key, String content) {
        Record row = mock(Record.class);
        when(row.get("kind", String.class)).thenReturn(kind);
        when(row.get("artifact_key", String.class)).thenReturn(key);
        when(row.get("content", String.class)).thenReturn(content);
        return row;
    }
}
