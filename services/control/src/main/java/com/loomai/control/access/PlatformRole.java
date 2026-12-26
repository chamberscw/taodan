package com.loomai.control.access;

import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Platform role catalog from LMA-PRD-002 §2.3 (FR-07-01).
 *
 * <p>These are platform roles. Application roles from AppSpec /
 * PermissionPolicy (e.g. role.purchase_specialist) are never members of this
 * enum and can never grant platform actions.</p>
 */
public enum PlatformRole {
    PLATFORM_ADMIN("platform_admin", "平台管理员",
            "管理租户、用户、SSO、模型网关、连接器、配额和系统策略；默认不编辑项目工件、不批准生产发布。",
            EnumSet.of(Scope.TENANT), actions(
                    "tenant.manage", "tenant.user.manage", "tenant.sso.manage",
                    "tenant.model_gateway.manage", "tenant.connector.manage", "tenant.quota.manage",
                    "role.assign", "audit.read")),
    APP_OWNER("app_owner", "应用所有者",
            "创建/归档/删除项目，邀请成员，设定项目角色，编辑并确认规格与工件，管理发布请求；不能审批自己提交的生产发布。",
            EnumSet.of(Scope.TENANT, Scope.PROJECT), actions(
                    "project.read", "project.create", "project.archive", "project.delete",
                    "project.member.read", "project.member.manage", "project.audit.read",
                    "spec.edit", "spec.confirm", "artifact.edit", "test.run", "change.request",
                    "change.accept.r1r2", "release.request", "release.read", "runtime.access")),
    BUILDER("builder", "构建者（公民开发者）",
            "编辑需求、确认 AppSpec（H1）、设计工件、运行测试、提出变更与发布请求、接受授权范围内的 R1/R2 变更。",
            EnumSet.of(Scope.PROJECT), actions(
                    "project.read", "spec.edit", "spec.confirm", "artifact.edit", "test.run", "change.request",
                    "change.accept.r1r2", "release.request", "release.read")),
    BUSINESS_OWNER("business_owner", "业务负责人",
            "确认 AppSpec 的 H1；对业务规则与影响作决定；查看本人应用的运行指标；在授权下接受 R1/R2 变更。",
            EnumSet.of(Scope.PROJECT), actions(
                    "project.read", "spec.confirm", "change.accept.r1r2", "release.read")),
    RELEASE_APPROVER("release_approver", "发布审批人",
            "查看发布清单、测试与审计；批准/拒绝 H3；可暂停灰度；不能编辑工件，也不能审批自己提交的发布。",
            EnumSet.of(Scope.PROJECT), actions(
                    "project.read", "release.read", "release.approve", "release.pause", "project.audit.read")),
    RUNTIME_USER("runtime_user", "运行用户",
            "在授予的应用角色下创建、填写、提交、审批、转交任务；不能进入设计态。",
            EnumSet.of(Scope.PROJECT), actions("runtime.access")),
    AUDITOR("auditor", "审计员",
            "只读查看项目级/租户级审计、评测与发布记录；不能编辑或删除审计，也不能操作业务任务。",
            EnumSet.of(Scope.TENANT), actions(
                    "audit.read", "audit.export", "project.read", "project.audit.read", "release.read"));

    public enum Scope { TENANT, PROJECT }

    private final String code;
    private final String label;
    private final String description;
    private final Set<Scope> assignableScopes;
    private final Set<String> actions;

    PlatformRole(String code, String label, String description, Set<Scope> scopes, Set<String> actions) {
        this.code = code;
        this.label = label;
        this.description = description;
        this.assignableScopes = Set.copyOf(scopes);
        this.actions = Set.copyOf(actions);
    }

    public String code() { return code; }
    public String label() { return label; }
    public String description() { return description; }
    public Set<Scope> assignableScopes() { return assignableScopes; }
    public Set<String> actions() { return actions; }
    public boolean assignableIn(Scope scope) { return assignableScopes.contains(scope); }

    public static Optional<PlatformRole> fromCode(String code) {
        if (code == null) return Optional.empty();
        for (PlatformRole role : values()) if (role.code.equals(code)) return Optional.of(role);
        return Optional.empty();
    }

    public static Set<String> allActions() {
        var result = new LinkedHashSet<String>();
        for (PlatformRole role : values()) result.addAll(role.actions);
        return Set.copyOf(result);
    }

    public static Set<String> actionsFor(Iterable<String> roleCodes) {
        var result = new LinkedHashSet<String>();
        for (String code : roleCodes) fromCode(code).ifPresent(role -> result.addAll(role.actions));
        return Set.copyOf(result);
    }

    public static List<String> roleCodesWithAction(String action) {
        return java.util.Arrays.stream(values())
                .filter(role -> role.actions.contains(action)).map(PlatformRole::code).toList();
    }

    private static Set<String> actions(String... actions) {
        return Set.of(actions);
    }
}
