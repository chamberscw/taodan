package com.loomai.control.runtime;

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
import java.util.UUID;

/** Fires due task SLA timers once, posts overdue notifications and records a system action. */
@Service
public class RuntimeTimerWorker {
    private static final Logger log = LoggerFactory.getLogger(RuntimeTimerWorker.class);
    private static final UUID SYSTEM_ACTOR = new UUID(0, 0);
    private final DSLContext db;
    private final TransactionTemplate tx;
    private final boolean enabled;
    public RuntimeTimerWorker(DSLContext db, TransactionTemplate tx, @Value("${loom.runtime.timer-enabled:true}") boolean enabled) {
        this.db = db; this.tx = tx; this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${loom.runtime.timer-poll-ms:5000}")
    public void poll() {
        if (!enabled) return;
        try {
            List<UUID> ids = db.fetch("select id from control.runtime_timer where status = 'scheduled' and due_at <= current_timestamp(6) "
                    + "order by due_at limit 100").map(r -> Ids.fromBytes(r.get("id", byte[].class)));
            for (UUID id : ids) fire(id);
        } catch (RuntimeException e) { log.warn("runtime timer poll failed: {}", e.getMessage()); }
    }

    private void fire(UUID timerId) {
        try {
            Boolean fired = tx.execute(status -> {
                Record r = db.fetchOne("select t.id, t.tenant_id, t.project_id, t.instance_id, t.task_id, t.node_id, t.timer_id, "
                        + "r.title, r.assignee_role_id, r.assignee_user_id, r.status as task_status "
                        + "from control.runtime_timer t join control.runtime_task r on r.id = t.task_id and r.tenant_id = t.tenant_id "
                        + "where t.id = ? and t.status = 'scheduled' and t.due_at <= current_timestamp(6) for update skip locked", Ids.binary(timerId));
                if (r == null) return false;
                if (!"open".equals(r.get("task_status", String.class))) {
                    db.execute("update control.runtime_timer set status = 'cancelled' where id = ? and status = 'scheduled'", Ids.binary(timerId));
                    return true;
                }
                UUID tenant = Ids.fromBytes(r.get("tenant_id", byte[].class));
                UUID project = Ids.fromBytes(r.get("project_id", byte[].class));
                UUID instance = Ids.fromBytes(r.get("instance_id", byte[].class));
                UUID task = Ids.fromBytes(r.get("task_id", byte[].class));
                String title = r.get("title", String.class);
                db.execute("update control.runtime_timer set status = 'fired', fired_at = current_timestamp(6) where id = ? and status = 'scheduled'", Ids.binary(timerId));
                db.execute("insert ignore into control.runtime_notification (id, tenant_id, project_id, instance_id, task_id, recipient_user_id, recipient_role_id, kind, title, message, source_key) "
                                + "values (?, ?, ?, ?, ?, ?, ?, 'task_overdue', ?, ?, ?)", Ids.binary(Ids.uuidv7()), Ids.binary(tenant), Ids.binary(project),
                        Ids.binary(instance), Ids.binary(task), r.get("assignee_user_id", byte[].class), r.get("assignee_role_id", String.class),
                        "待办超时：" + title, "任务 " + title + " 已超过 SLA 截止时间", "timer:" + timerId + ":overdue");
                db.execute("insert into control.runtime_task_action (id, tenant_id, project_id, instance_id, task_id, actor_id, action, comment, result_json, trace_id) "
                                + "values (?, ?, ?, ?, ?, ?, 'sla_breached', ?, ?, ?)", Ids.binary(Ids.uuidv7()), Ids.binary(tenant), Ids.binary(project),
                        Ids.binary(instance), Ids.binary(task), Ids.binary(SYSTEM_ACTOR), "timer " + r.get("timer_id", String.class),
                        "{\"timerId\":\"" + timerId + "\"}", org.slf4j.MDC.get("traceId"));
                db.execute("insert into ops.audit_event (id, tenant_id, project_id, actor_type, actor_id, action, object_type, object_id, detail, trace_id, occurred_at) "
                                + "values (?, ?, ?, 'system', 'scheduler', 'runtime.sla_breached', 'runtimeTask', ?, ?, ?, current_timestamp(6))",
                        Ids.binary(Ids.uuidv7()), Ids.binary(tenant), Ids.binary(project), task.toString(),
                        "{\"timerId\":\"" + timerId + "\",\"nodeId\":\"" + r.get("node_id", String.class) + "\"}", org.slf4j.MDC.get("traceId"));
                return true;
            });
            if (Boolean.TRUE.equals(fired)) log.info("runtime timer {} fired", timerId);
        } catch (RuntimeException e) { log.warn("runtime timer {} failed: {}", timerId, e.getMessage()); }
    }
}
