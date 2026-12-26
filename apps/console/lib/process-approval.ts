import type { DesignerProcessNode } from "./types";

export type ApprovalMode = "single" | "all" | "any" | "ratio";

export const APPROVAL_MODE_OPTIONS: Array<{ value: ApprovalMode; label: string; hint: string }> = [
  { value: "single", label: "单人审批（默认）", hint: "按节点审批人分配生成一条待办。" },
  { value: "all", label: "会签（全部同意）", hint: "按应用角色全部持有人各生成一条待办，全部同意才流转；任一驳回即拒绝。" },
  { value: "any", label: "或签（任一同意）", hint: "按应用角色全部持有人各生成一条待办，任一人同意即流转并取消其余待办；全部驳回才拒绝。" },
  { value: "ratio", label: "比例会签（达到人数即通过）", hint: "按应用角色全部持有人各生成一条待办，同意人数达到设定人数即流转；剩余待办不足以达标时拒绝。" },
];

export function approvalModeOf(node: Pick<DesignerProcessNode, "approvalMode"> | null | undefined): ApprovalMode {
  const mode = node?.approvalMode;
  return mode === "all" || mode === "any" || mode === "ratio" ? mode : "single";
}

export function isMultiApprovalMode(mode: string | null | undefined): boolean {
  return mode === "all" || mode === "any" || mode === "ratio";
}

/** 会签 / 或签 / 比例会签按应用角色持有人逐人生成待办，因此仅支持 assignment.kind = role。 */
export function requiresRoleAssignment(mode: ApprovalMode): boolean {
  return mode === "all" || mode === "any" || mode === "ratio";
}

export function normalizeRequiredApprovals(value: unknown): number {
  const num = typeof value === "number" ? value : Number(value);
  if (!Number.isFinite(num) || num < 1) return 1;
  return Math.floor(num);
}

/** 节点角标：会签 / 或签 / 比例会签 · 需 N 人；单人审批返回 null（不显示角标）。 */
export function approvalBadge(node: Pick<DesignerProcessNode, "approvalMode" | "requiredApprovals"> | null | undefined): string | null {
  const mode = approvalModeOf(node);
  if (mode === "all") return "会签";
  if (mode === "any") return "或签";
  if (mode === "ratio") return `比例会签 · 需 ${normalizeRequiredApprovals(node?.requiredApprovals)} 人`;
  return null;
}

/** 任务中心 / 任务详情上的分组进度文案：会签 · 已通过 1/3；非分组任务返回 null。 */
export function groupProgressLabel(approvalMode?: string | null, approvedCount?: number | null, totalTasks?: number | null): string | null {
  if (!isMultiApprovalMode(approvalMode) || totalTasks == null) return null;
  const name = approvalMode === "all" ? "会签" : approvalMode === "any" ? "或签" : "比例会签";
  return `${name} · 已通过 ${approvedCount ?? 0}/${totalTasks}`;
}
