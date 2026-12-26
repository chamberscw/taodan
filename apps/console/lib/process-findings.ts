import type { DesignerProcessFlow, DesignerProcessNode } from "./types";

type FindingLike = { gate: string; code: string; path: string; message: string };

const FINDING_GUIDES: Record<string, { title: string; hint: string }> = {
  PROCESS_SPEC_MISSING: { title: "流程内容缺少 spec 定义", hint: "请检查流程工件 JSON 是否包含 spec 对象。" },
  PROCESS_KEY_REQUIRED: { title: "流程标识 processKey 为空", hint: "流程必须填写 processKey，请检查工件 spec.processKey。" },
  PROCESS_NODES_MISSING: { title: "流程没有节点", hint: "至少保留一个开始事件与一个结束事件，并从开始事件连线到结束事件。" },
  PROCESS_TOO_MANY_NODES: { title: "节点数量超过 MVP 上限（15 个）", hint: "请精简流程节点，MVP 流程最多支持 15 个节点。" },
  NODE_ID_REQUIRED: { title: "存在未填写 ID 的节点", hint: "每个节点都必须有唯一的节点 ID。" },
  NODE_ID_DUPLICATE: { title: "节点 ID 重复", hint: "两个节点使用了相同 ID，请删除重复节点或重新添加节点。" },
  NODE_TYPE_UNKNOWN: { title: "节点类型不受支持", hint: "节点类型只能是开始事件、结束事件、用户任务或排他网关。" },
  TASK_ASSIGNMENT_INVALID: { title: "用户任务未配置有效的审批人方式", hint: "请在右侧「节点属性 → 审批人 assignment.kind」选择发起人、应用角色或指定用户。" },
  TASK_USER_REQUIRED: { title: "审批方式选为指定用户但未填写 userId", hint: "点击定位该用户任务，在右侧属性面板补填用户 ID（UUID），或改回其他审批方式。" },
  TASK_ROLE_REQUIRED: { title: "审批方式选为应用角色但未填写 roleId", hint: "点击定位该用户任务，在右侧属性面板补填角色 ID（如 role.approver），或改回其他审批方式。" },
  PROCESS_START_COUNT: { title: "开始事件（startEvent）数量不为 1", hint: "流程必须且只能有 1 个开始事件；若已删除请从工具栏「+ 开始事件」补回，多余的请删除。" },
  PROCESS_END_REQUIRED: { title: "缺少结束事件（endEvent）", hint: "请通过工具栏「+ 结束事件」添加结束节点，并把末级任务/网关分支连到结束事件。" },
  PROCESS_FLOWS_MISSING: { title: "连线数量不足（少于 2 条）", hint: "请按住节点四周端口拖出连线，至少保证「开始 → 任务 → 结束」两条连线。" },
  FLOW_ID_REQUIRED: { title: "存在未填写 ID 的连线", hint: "请删除该连线后重新拖出连线。" },
  FLOW_ID_DUPLICATE: { title: "连线 ID 重复", hint: "请删除重复的连线后重新连接。" },
  FLOW_ENDPOINT_UNKNOWN: { title: "连线指向了已删除或不存在的节点", hint: "请删除该悬空连线，或选中连线后在右侧重新选择有效的起点与终点。" },
  START_HAS_INCOMING: { title: "开始事件不允许有流入连线", hint: "开始节点只能流出不能流入，请点击定位后删除指向开始节点的连线。" },
  END_HAS_OUTGOING: { title: "结束事件不允许有流出连线", hint: "结束节点只能流入不能流出，请点击定位后删除从结束节点连出的连线。" },
  PROCESS_UNREACHABLE: { title: "存在从开始节点无法到达的孤立节点", hint: "从开始事件或其他可达节点拖一条连线到该孤立节点，或删除未使用的孤立节点。" },
  PROCESS_NO_EXIT_PATH: { title: "存在无法走到结束事件的节点", hint: "为该节点补一条通往结束事件（或其他能到达结束节点的下游节点）的连线。" },
  GATEWAY_NEEDS_TWO_OUTGOING: { title: "排他网关至少需要两条流出分支", hint: "点击定位该排他网关，按住其右侧/下方端口再拖出至少一条分支连线到目标节点。" },
  GATEWAY_DEFAULT_MISSING: { title: "排他网关未设置默认分支", hint: "选中该网关的任一条流出连线，点击「设为网关默认分支」，或在网关属性「默认分支」下拉中选择一条。" },
  GATEWAY_DEFAULT_NOT_OUTGOING: { title: "网关默认分支不是该网关自身的流出连线", hint: "选中该网关，在右侧「默认分支（defaultFlow）」下拉中重新选择一条它的流出连线。" },
  GATEWAY_DEFAULT_CONDITION: { title: "网关默认分支不能附带条件表达式", hint: "点击定位该连线，点击「设为默认分支（清除条件）」或清空 condition JSON。" },
  GATEWAY_BRANCH_CONDITION_MISSING: { title: "网关的非默认分支缺少条件表达式", hint: "选中该非默认分支连线，在右侧条件编辑器选择字段、运算符与值生成条件，或点「填入示例条件」；若希望它无条件流转，请点「设为网关默认分支」。" },
  TIMERS_NOT_ARRAY: { title: "定时器 timers 必须是数组", hint: "请清除非法 timers 配置后重新通过「添加 timer」创建。" },
  TIMER_ID_INVALID: { title: "定时器 ID 为空或重复", hint: "请删除该 timer 后重新添加。" },
  TIMER_NOT_ON_USERTASK: { title: "定时器只能挂在用户任务上", hint: "请删除该 timer，在用户任务节点上重新添加。" },
  TIMER_TOO_MANY: { title: "同一用户任务挂有多个定时器", hint: "每个用户任务最多保留 1 个 timer，请删除多余的 timer。" },
  TIMER_DURATION_INVALID: { title: "定时器 duration 不是有效的正时长", hint: "请按 ISO 8601 格式填写正时长，例如 PT24H（24 小时）、PT30M（30 分钟）或 P1D（1 天）。" },
  FLOW_CONDITION_VAR_UNKNOWN: { title: "分支条件引用的变量不存在", hint: "请在右侧条件编辑器下拉框中选择已有的表单字段（form.xxx）或已声明流程变量（process.xxx），不要手写不存在的变量名。" },
  FORM_REF_NOT_FOUND: { title: "节点绑定的表单 formRef 不存在", hint: "请在节点属性「绑定表单」下拉中重新选择项目内已有的表单。" },
  TASK_APPROVAL_MODE_INVALID: { title: "审批方式 approvalMode 不受支持", hint: "审批方式只能是单人审批（single，默认）、会签（all）、或签（any）或比例会签（ratio），请在右侧节点属性重新选择。" },
  TASK_APPROVAL_MODE_UNSUPPORTED_ASSIGNEE: { title: "会签 / 或签 / 比例会签仅支持应用角色", hint: "多人审批按应用角色的全部持有人逐人生成待办：请把审批人改为「应用角色 role」并填写 roleId，或把审批方式改回单人审批。" },
  TASK_APPROVAL_RATIO_INVALID: { title: "比例会签未填写有效的通过人数", hint: "选择「比例会签」后，请在右侧节点属性填写「通过所需人数」（≥ 1 的整数，例如 3 人中需 2 人同意填 2）。" },
};

export function explainProcessFinding(finding: FindingLike): { title: string; hint: string } {
  return FINDING_GUIDES[finding.code] ?? { title: finding.code, hint: finding.message };
}

export function findingSelection(
  finding: FindingLike,
  nodes: DesignerProcessNode[],
  flows: DesignerProcessFlow[],
): { kind: "node" | "flow"; id: string } | null {
  const nodeMatch = /^\/spec\/nodes\/(\d+)/.exec(finding.path);
  if (nodeMatch) {
    const node = nodes[Number(nodeMatch[1])];
    if (node) return { kind: "node", id: node.id };
  }
  const flowMatch = /^\/spec\/flows\/(\d+)/.exec(finding.path);
  if (flowMatch) {
    const flow = flows[Number(flowMatch[1])];
    if (flow) return { kind: "flow", id: flow.id };
  }
  const flowById = flows.find((flow) => finding.message.includes(flow.id) || finding.path.includes(flow.id));
  if (flowById) return { kind: "flow", id: flowById.id };
  const nodeById = nodes.find((node) => finding.message.includes(node.id));
  if (nodeById) return { kind: "node", id: nodeById.id };
  return null;
}
