package com.loomai.control.aigovernance;

import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.governance.AuditTrailService;
import com.loomai.control.project.ProjectService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Per-project monthly AI budget: model invocation gate, spend ledger, concurrency limit and adjustments. */
@Service
public class AiCostService {
    public record BudgetPolicyView(UUID projectId, boolean configured, boolean enabled, long monthlyBudgetMicros, int warningPercent,
                                   int maxConcurrentAgentRuns, long inputPriceMicrosPerMillion, long outputPriceMicrosPerMillion,
                                   Instant updatedAt, UUID updatedBy) {}
    public record BudgetSummary(long usedMicros, long remainingMicros, double usedPercent, String status, long activeAgentRuns,
                                List<String> alerts) {}
    public record BudgetOverview(BudgetPolicyView policy, BudgetSummary summary) {}
    public record UpdateBudgetRequest(Boolean enabled, Long monthlyBudgetMicros, Integer warningPercent, Integer maxConcurrentAgentRuns,
                                      Long inputPriceMicrosPerMillion, Long outputPriceMicrosPerMillion, String reason) {}
    public record AdjustmentRequest(Long amountMicros, String reason) {}
    public record SpendEntryView(UUID id, String kind, long amountMicros, Integer promptTokens, Integer completionTokens, String provider,
                                 String model, String referenceId, String reason, UUID createdBy, Instant occurredAt) {}
    private static final long DEFAULT_BUDGET = 10_000_000L, DEFAULT_INPUT_PRICE = 500_000L, DEFAULT_OUTPUT_PRICE = 1_500_000L;

    private final DSLContext db; private final WorkspaceContext workspace; private final ProjectService projects; private final AuditTrailService audit;
    public AiCostService(DSLContext db, WorkspaceContext workspace, ProjectService projects, AuditTrailService audit) {
        this.db = db; this.workspace = workspace; this.projects = projects; this.audit = audit;
    }

    public BudgetOverview overview(UUID projectId) {
        projects.get(projectId);
        BudgetPolicyView p = policyView(projectId); long used = usedThisMonth(projectId); long remaining = p.monthlyBudgetMicros() - used;
        long active = activeAgentRuns(projectId);
        String status = !p.enabled() ? "disabled" : used >= p.monthlyBudgetMicros() ? "exceeded" : used >= warningThreshold(p) ? "warning" : "ok";
        List<String> alerts = new ArrayList<>();
        if (!p.enabled()) alerts.add("BUDGET_DISABLED");
        else if (used >= p.monthlyBudgetMicros()) alerts.add("BUDGET_EXCEEDED");
        else if (used >= warningThreshold(p)) alerts.add("BUDGET_WARNING");
        if (p.enabled() && active >= p.maxConcurrentAgentRuns()) alerts.add("CONCURRENCY_AT_LIMIT");
        return new BudgetOverview(p, new BudgetSummary(used, remaining, p.monthlyBudgetMicros() == 0 ? 100 : (double) used * 100 / p.monthlyBudgetMicros(),
                status, active, alerts));
    }
    public List<SpendEntryView> spend(UUID projectId, int limit) {
        projects.get(projectId); int n = Math.max(1, Math.min(limit, 500));
        return db.fetch("select * from control.ai_spend_ledger where tenant_id = ? and project_id = ? order by occurred_at desc, id desc limit ?",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId), n).map(this::mapSpend);
    }
    @Transactional
    public BudgetPolicyView update(UUID projectId, UpdateBudgetRequest request) {
        projects.get(projectId);
        Record old = policy(projectId);
        long budget = request == null || request.monthlyBudgetMicros() == null ? old == null ? DEFAULT_BUDGET : old.get("monthly_budget_micros", Long.class) : request.monthlyBudgetMicros();
        int warning = request == null || request.warningPercent() == null ? old == null ? 80 : old.get("warning_percent", Integer.class) : request.warningPercent();
        int concurrency = request == null || request.maxConcurrentAgentRuns() == null ? old == null ? 2 : old.get("max_concurrent_agent_runs", Integer.class) : request.maxConcurrentAgentRuns();
        long inPrice = request == null || request.inputPriceMicrosPerMillion() == null ? old == null ? DEFAULT_INPUT_PRICE : old.get("input_price_micros_per_million", Long.class) : request.inputPriceMicrosPerMillion();
        long outPrice = request == null || request.outputPriceMicrosPerMillion() == null ? old == null ? DEFAULT_OUTPUT_PRICE : old.get("output_price_micros_per_million", Long.class) : request.outputPriceMicrosPerMillion();
        boolean enabled = request == null || request.enabled() == null ? old == null || old.get("enabled", Boolean.class) : request.enabled();
        if (budget < 0 || warning < 1 || warning > 100 || concurrency < 1 || inPrice < 0 || outPrice < 0)
            throw ApiException.badRequest("AI_BUDGET_INVALID", "Budget amounts/prices must be non-negative, warning 1-100, concurrency >= 1");
        db.execute("insert into control.ai_budget_policy (project_id, tenant_id, enabled, monthly_budget_micros, warning_percent, max_concurrent_agent_runs, "
                        + "input_price_micros_per_million, output_price_micros_per_million, updated_by, updated_at) values (?, ?, ?, ?, ?, ?, ?, ?, ?, current_timestamp(6)) "
                        + "on duplicate key update enabled = values(enabled), monthly_budget_micros = values(monthly_budget_micros), warning_percent = values(warning_percent), "
                        + "max_concurrent_agent_runs = values(max_concurrent_agent_runs), input_price_micros_per_million = values(input_price_micros_per_million), "
                        + "output_price_micros_per_million = values(output_price_micros_per_million), updated_by = values(updated_by), updated_at = current_timestamp(6)",
                Ids.binary(projectId), Ids.binary(workspace.tenantId()), enabled, budget, warning, concurrency, inPrice, outPrice, Ids.binary(workspace.actorId()));
        audit.record(projectId, "user", workspace.actorId().toString(), null, "ai_budget.updated", "aiBudget", projectId.toString(), null,
                Map.of("enabled", enabled, "monthlyBudgetMicros", budget, "warningPercent", warning, "maxConcurrentAgentRuns", concurrency, "reason", request == null || request.reason() == null ? "" : request.reason()));
        return policyView(projectId);
    }
    @Transactional
    public SpendEntryView adjust(UUID projectId, AdjustmentRequest request) {
        projects.get(projectId);
        if (request == null || request.amountMicros() == null || request.amountMicros() == 0) throw ApiException.badRequest("AI_ADJUSTMENT_AMOUNT_REQUIRED", "amountMicros must be non-zero");
        if (request.reason() == null || request.reason().isBlank()) throw ApiException.badRequest("AI_ADJUSTMENT_REASON_REQUIRED", "reason is required");
        UUID id = Ids.uuidv7();
        db.execute("insert into control.ai_spend_ledger (id, tenant_id, project_id, kind, amount_micros, reason, created_by, occurred_at) "
                        + "values (?, ?, ?, 'manual_adjustment', ?, ?, ?, current_timestamp(6))", Ids.binary(id), Ids.binary(workspace.tenantId()),
                Ids.binary(projectId), request.amountMicros(), request.reason().trim(), Ids.binary(workspace.actorId()));
        audit.record(projectId, "user", workspace.actorId().toString(), null, "ai_budget.adjusted", "aiSpendLedger", id.toString(), null,
                Map.of("amountMicros", request.amountMicros(), "reason", request.reason().trim()));
        return mapSpend(db.fetchOne("select * from control.ai_spend_ledger where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(id)));
    }
    /** Gate before a model provider call. No policy or disabled policy = unrestricted. */
    public void assertCanSpend(UUID projectId) {
        if (projectId == null) return;
        projects.get(projectId); Record p = policy(projectId);
        if (p == null || !p.get("enabled", Boolean.class)) return;
        long budget = p.get("monthly_budget_micros", Long.class), used = usedThisMonth(projectId);
        if (used >= budget) throw ApiException.conflict("AI_BUDGET_EXCEEDED", "Monthly AI budget exhausted", Map.of("usedMicros", used, "monthlyBudgetMicros", budget));
    }
    /** Gate before creating/executing an AgentRun. Active states count toward project concurrency. */
    public void assertAgentConcurrency(UUID projectId) {
        Record p = policy(projectId); if (p == null || !p.get("enabled", Boolean.class)) return;
        long active = activeAgentRuns(projectId); int max = p.get("max_concurrent_agent_runs", Integer.class);
        if (active >= max) throw ApiException.conflict("AGENT_CONCURRENCY_LIMIT", "Project concurrent agent-run limit reached", Map.of("activeRuns", active, "maxConcurrentAgentRuns", max));
    }
    /** Record actual provider token usage and cost in the ledger. Cost is micro-currency. */
    public long recordModelInvocation(UUID projectId, String provider, String model, Integer promptTokens, Integer completionTokens) {
        if (projectId == null) return 0;
        Record p = policy(projectId); long inPrice = p == null ? DEFAULT_INPUT_PRICE : p.get("input_price_micros_per_million", Long.class);
        long outPrice = p == null ? DEFAULT_OUTPUT_PRICE : p.get("output_price_micros_per_million", Long.class);
        int pt = promptTokens == null ? 0 : Math.max(0, promptTokens), ct = completionTokens == null ? 0 : Math.max(0, completionTokens);
        long cost = ceilMicros(pt, inPrice) + ceilMicros(ct, outPrice);
        long before = usedThisMonth(projectId);
        UUID id = Ids.uuidv7(); String trace = MDC.get("traceId");
        db.execute("insert into control.ai_spend_ledger (id, tenant_id, project_id, kind, amount_micros, prompt_tokens, completion_tokens, provider, model, reference_id, created_by, occurred_at) "
                        + "values (?, ?, ?, 'model_invocation', ?, ?, ?, ?, ?, ?, ?, current_timestamp(6))", Ids.binary(id), Ids.binary(workspace.tenantId()),
                Ids.binary(projectId), cost, promptTokens, completionTokens, provider, model, trace == null ? "" : trace, Ids.binary(workspace.actorId()));
        if (p != null && p.get("enabled", Boolean.class)) {
            long after = before + cost, budget = p.get("monthly_budget_micros", Long.class); int warning = p.get("warning_percent", Integer.class);
            long warnAt = warningThreshold(new BudgetPolicyView(projectId, true, true, budget, warning, p.get("max_concurrent_agent_runs", Integer.class),
                    p.get("input_price_micros_per_million", Long.class), p.get("output_price_micros_per_million", Long.class), null, null));
            if (before < budget && after >= budget) audit.record(projectId, "system", workspace.actorId().toString(), null, "ai_budget.exceeded", "aiBudget", projectId.toString(), null, Map.of("usedMicros", after, "monthlyBudgetMicros", budget));
            else if (before < warnAt && after >= warnAt) audit.record(projectId, "system", workspace.actorId().toString(), null, "ai_budget.warning_reached", "aiBudget", projectId.toString(), null, Map.of("usedMicros", after, "warningThresholdMicros", warnAt));
        }
        return cost;
    }
    public BudgetPolicyView policyView(UUID projectId) {
        Record r = policy(projectId);
        if (r == null) return new BudgetPolicyView(projectId, false, false, DEFAULT_BUDGET, 80, 2, DEFAULT_INPUT_PRICE, DEFAULT_OUTPUT_PRICE, null, null);
        return new BudgetPolicyView(projectId, true, r.get("enabled", Boolean.class), r.get("monthly_budget_micros", Long.class), r.get("warning_percent", Integer.class),
                r.get("max_concurrent_agent_runs", Integer.class), r.get("input_price_micros_per_million", Long.class), r.get("output_price_micros_per_million", Long.class),
                instant(r.get("updated_at", LocalDateTime.class)), Ids.fromBytes(r.get("updated_by", byte[].class)));
    }
    public long usedThisMonth(UUID projectId) {
        Number n = db.fetchOne("select coalesce(sum(amount_micros), 0) as n from control.ai_spend_ledger where tenant_id = ? and project_id = ? "
                + "and occurred_at >= date_format(current_timestamp(6), '%Y-%m-01')", Ids.binary(workspace.tenantId()), Ids.binary(projectId)).get("n", Number.class);
        return n == null ? 0 : n.longValue();
    }
    public long activeAgentRuns(UUID projectId) {
        Number n = db.fetchOne("select count(*) as n from agent.agent_run where tenant_id = ? and project_id = ? and state in ('queued','planning','verifying','generating')",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId)).get("n", Long.class);
        return n == null ? 0 : n.longValue();
    }
    private Record policy(UUID projectId) { return db.fetchOne("select * from control.ai_budget_policy where tenant_id = ? and project_id = ?", Ids.binary(workspace.tenantId()), Ids.binary(projectId)); }
    private long warningThreshold(BudgetPolicyView p) { return (long) Math.ceil(p.monthlyBudgetMicros() * (p.warningPercent() / 100.0)); }
    private static long ceilMicros(int tokens, long pricePerMillion) { return tokens == 0 || pricePerMillion == 0 ? 0 : (long) Math.ceil(tokens * (double) pricePerMillion / 1_000_000d); }
    private SpendEntryView mapSpend(Record r) {
        return new SpendEntryView(Ids.fromBytes(r.get("id", byte[].class)), r.get("kind", String.class), r.get("amount_micros", Long.class),
                r.get("prompt_tokens", Integer.class), r.get("completion_tokens", Integer.class), r.get("provider", String.class), r.get("model", String.class),
                r.get("reference_id", String.class), r.get("reason", String.class), Ids.fromBytes(r.get("created_by", byte[].class)),
                instant(r.get("occurred_at", LocalDateTime.class)));
    }
    private static Instant instant(LocalDateTime v) { return v == null ? null : v.toInstant(ZoneOffset.UTC); }
}
