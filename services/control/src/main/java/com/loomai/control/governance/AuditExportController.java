package com.loomai.control.governance;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
public class AuditExportController {
    private final AuditExportService service;
    public AuditExportController(AuditExportService service) { this.service = service; }

    @GetMapping("/v1/audit-events/export")
    public ResponseEntity<?> export(@RequestParam(defaultValue = "json") String format) {
        AuditExportService.AuditExport out = service.export();
        if ("csv".equalsIgnoreCase(format)) {
            String csv = toCsv(out);
            return ResponseEntity.ok().contentType(new MediaType("text", "csv"))
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=audit-export.csv")
                    .header("X-Audit-Seal", out.sealId().toString()).header("X-Audit-Root-Hash", out.rootHash())
                    .body(csv);
        }
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(out);
    }

    @GetMapping("/v1/audit-events/seals")
    public List<AuditExportService.SealView> seals(@RequestParam(defaultValue = "50") int limit) { return service.seals(limit); }

    @PostMapping("/v1/audit-events/seals/{sealId}/verify")
    public AuditExportService.VerifyResult verify(@PathVariable UUID sealId) { return service.verify(sealId); }

    private String toCsv(AuditExportService.AuditExport out) {
        StringBuilder sb = new StringBuilder("id,occurredAt,projectId,actorType,actorId,action,objectType,objectId,objectVersion,traceId,detail\n");
        for (AuditTrailService.EventView e : out.events()) {
            sb.append(e.id()).append(',').append(e.occurredAt()).append(',').append(e.projectId() == null ? "" : e.projectId()).append(',')
                    .append(cs(e.actorType())).append(',').append(cs(e.actorId())).append(',').append(cs(e.action())).append(',')
                    .append(cs(e.objectType())).append(',').append(cs(e.objectId())).append(',').append(cs(e.objectVersion())).append(',')
                    .append(cs(e.traceId())).append(',').append(cs(e.detail() == null ? "" : e.detail().toString())).append('\n');
        }
        return sb.toString();
    }
    private static String cs(String v) { return "\"" + (v == null ? "" : v.replace("\"", "\"\"")) + "\""; }
}
