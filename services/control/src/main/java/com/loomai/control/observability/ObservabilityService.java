package com.loomai.control.observability;

import com.loomai.control.governance.AuditExportService;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class ObservabilityService {
    public record RequestView(Instant since, long total, long serverErrors, long clientErrors, double errorRate,
                              double avgLatencyMs, double maxLatencyMs, Map<Integer, Long> statusCounts,
                              List<RequestMetricsFilter.RouteView> topRoutes) {}
    public record BusinessView(long agentRuns, long agentReviewReady, long agentFailed, double agentSuccessRate,
                               long feedbackTotal, long feedbackHelpful, double helpfulRate, long evalRuns,
                               long evalGatePassed, double evalPassRate, long releases, long rollbackCount,
                               long openInstances, long completedInstances, long openTasks, long overdueTasks,
                               long auditEvents, long auditSeals, Double averageTtfvSeconds,
                               long aiSpendMicrosThisMonth, long aiEnabledProjects, long aiExceededProjects) {}
    public record Alert(String code, String severity, String message, String value) {}
    public record Overview(Instant generatedAt, RequestView request, BusinessView business, List<Alert> alerts) {}

    private final DSLContext db;
    private final RequestMetricsFilter requests;
    private final WorkspaceContext workspace;
    private final AuditExportService auditExport;
    public ObservabilityService(DSLContext db, RequestMetricsFilter requests, WorkspaceContext workspace, AuditExportService auditExport) {
        this.db = db; this.requests = requests; this.workspace = workspace; this.auditExport = auditExport;
    }

    public Overview overview() {
        RequestMetricsFilter.Snapshot s = requests.snapshot();
        RequestView rq = new RequestView(Instant.ofEpochMilli(s.startedAt()), s.total(), s.serverErrors(), s.clientErrors(),
                s.total() == 0 ? 0 : (double) s.serverErrors() / s.total(), s.total() == 0 ? 0 : s.totalNanos() / 1_000_000.0 / s.total(),
                s.topRoutes().stream().mapToDouble(RequestMetricsFilter.RouteView::maxMs).max().orElse(0), s.statusCounts(), s.topRoutes());
        // One round trip for all business counters instead of ~18 separate count queries.
        Record counts = db.fetchOne("""
                select
                  (select count(*) from agent.agent_run where tenant_id = ?) as agent_total,
                  (select count(*) from agent.agent_run where tenant_id = ? and state in ('review_ready','applied')) as agent_ready,
                  (select count(*) from agent.agent_run where tenant_id = ? and state = 'failed') as agent_failed,
                  (select count(*) from assist.feedback where tenant_id = ?) as feedback_total,
                  (select count(*) from assist.feedback where tenant_id = ? and result = 'helpful') as feedback_helpful,
                  (select count(*) from control.evaluation_set_run where tenant_id = ?) as eval_runs,
                  (select count(*) from control.evaluation_set_run where tenant_id = ? and gate_passed = 1) as eval_passed,
                  (select count(*) from control.release where tenant_id = ?) as releases,
                  (select count(*) from ops.audit_event where tenant_id = ? and action = 'release.rolled_back') as rollbacks,
                  (select count(*) from control.process_instance where tenant_id = ? and status = 'running') as open_instances,
                  (select count(*) from control.process_instance where tenant_id = ? and status = 'completed') as completed_instances,
                  (select count(*) from control.runtime_task where tenant_id = ? and status = 'open') as open_tasks,
                  (select count(*) from control.runtime_task where tenant_id = ? and status = 'open' and due_at < current_timestamp(6)) as overdue_tasks,
                  (select count(*) from ops.audit_event where tenant_id = ?) as audit_events,
                  (select count(*) from ops.audit_seal where tenant_id = ?) as audit_seals,
                  (select coalesce(sum(amount_micros), 0) from control.ai_spend_ledger where tenant_id = ?
                     and occurred_at >= date_format(current_timestamp(6), '%Y-%m-01')) as ai_spend,
                  (select count(*) from control.ai_budget_policy where tenant_id = ? and enabled = 1) as ai_enabled,
                  (select count(*) from control.ai_budget_policy p where p.tenant_id = ? and p.enabled = 1 and
                     (select coalesce(sum(l.amount_micros), 0) from control.ai_spend_ledger l
                       where l.tenant_id = p.tenant_id and l.project_id = p.project_id
                       and l.occurred_at >= date_format(current_timestamp(6), '%Y-%m-01')) >= p.monthly_budget_micros) as ai_exceeded
                """, tenantArgs());
        long agentTotal = num(counts, "agent_total");
        long agentReady = num(counts, "agent_ready");
        long agentFailed = num(counts, "agent_failed");
        long feedback = num(counts, "feedback_total");
        long helpful = num(counts, "feedback_helpful");
        long evalRuns = num(counts, "eval_runs");
        long evalPassed = num(counts, "eval_passed");
        long releases = num(counts, "releases");
        long rollbackCount = num(counts, "rollbacks");
        long openInstances = num(counts, "open_instances");
        long completedInstances = num(counts, "completed_instances");
        long openTasks = num(counts, "open_tasks");
        long overdueTasks = num(counts, "overdue_tasks");
        long auditEvents = num(counts, "audit_events");
        long auditSeals = num(counts, "audit_seals");
        Double ttfv = ttfv();
        long aiSpend = num(counts, "ai_spend");
        long aiEnabled = num(counts, "ai_enabled");
        long aiExceeded = num(counts, "ai_exceeded");
        BusinessView b = new BusinessView(agentTotal, agentReady, agentFailed, agentTotal == 0 ? 0 : (double) agentReady / agentTotal, feedback, helpful,
                feedback == 0 ? 0 : (double) helpful / feedback, evalRuns, evalPassed, evalRuns == 0 ? 0 : (double) evalPassed / evalRuns,
                releases, rollbackCount, openInstances, completedInstances, openTasks, overdueTasks, auditEvents, auditSeals, ttfv,
                aiSpend, aiEnabled, aiExceeded);
        List<Alert> alerts = new ArrayList<>();
        if (s.total() >= 20 && (double) s.serverErrors() / s.total() > 0.05)
            alerts.add(new Alert("HTTP_ERROR_RATE_HIGH", "high", "HTTP 5xx rate above 5%", String.valueOf(rq.errorRate())));
        if (agentFailed > 0) alerts.add(new Alert("AGENT_RUNS_FAILED", "medium", agentFailed + " agent run(s) failed", String.valueOf(agentFailed)));
        if (evalRuns > 0 && evalPassed < evalRuns) alerts.add(new Alert("EVALUATION_GATE_FAILED", "medium", "some evaluation-set runs failed the gate", (evalRuns - evalPassed) + " of " + evalRuns));
        if (rollbackCount > 0) alerts.add(new Alert("RELEASE_ROLLBACK_OCCURRED", "info", rollbackCount + " release rollback(s) recorded", String.valueOf(rollbackCount)));
        if (overdueTasks > 0) alerts.add(new Alert("RUNTIME_TASKS_OVERDUE", "medium", overdueTasks + " open task(s) are overdue", String.valueOf(overdueTasks)));
        if (aiExceeded > 0) alerts.add(new Alert("AI_BUDGET_EXCEEDED", "high", aiExceeded + " project AI budget(s) exceeded", String.valueOf(aiExceeded)));
        try { var seals = auditExport.seals(1); if (!seals.isEmpty()) { var v = auditExport.verify(seals.get(0).id()); if (!v.valid()) alerts.add(new Alert("AUDIT_SEAL_MISMATCH", "critical", "latest audit seal did not verify", v.sealId().toString())); } } catch (RuntimeException ignored) { }
        return new Overview(Instant.now(), rq, b, alerts);
    }

    /** 18 tenant-scoped scalar subqueries in the business overview query. */
    private Object[] tenantArgs() {
        Object[] args = new Object[18];
        java.util.Arrays.fill(args, Ids.binary(workspace.tenantId()));
        return args;
    }
    private static long num(Record r, String column) {
        Number n = r == null ? null : r.get(column, Number.class);
        return n == null ? 0 : n.longValue();
    }
    private Double ttfv() {
        Record r = db.fetchOne("""
                select avg(timestampdiff(second, req.first_at, dep.first_at)) as seconds
                from (select project_id, min(created_at) first_at from control.requirement where tenant_id = ? group by project_id) req
                join (select project_id, min(started_at) first_at from control.deployment where tenant_id = ? and environment = 'prod' group by project_id) dep
                  on dep.project_id = req.project_id
                """, Ids.binary(workspace.tenantId()), Ids.binary(workspace.tenantId()));
        if (r == null) return null;
        Object v = r.get("seconds");
        return v == null ? null : ((Number) v).doubleValue();
    }
}
