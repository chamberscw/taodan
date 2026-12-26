export type ValidationGateInfo = {
  id: string;
  label: string;
  description: string;
};

export const VALIDATION_GATES: ValidationGateInfo[] = [
  {
    id: "G0",
    label: "结构校验",
    description: "检查工件 IR 格式、必填字段、字段类型、规则行结构及 Patch 操作是否合法。",
  },
  {
    id: "G1",
    label: "引用校验",
    description: "检查表单引用、规则引用、字段引用、权限策略引用与角色等跨工件引用是否存在。",
  },
  {
    id: "G2",
    label: "语义校验",
    description: "检查流程节点连通性、条件变量、规则比较类型匹配与 P0 验收用例覆盖等业务语义。",
  },
  {
    id: "G3",
    label: "权限安全",
    description: "检查视图角色绑定与字段级授权是否符合 PermissionPolicy，防止越权访问。",
  },
  {
    id: "G4",
    label: "执行测试",
    description: "运行 TestCase 测试用例的确定性模拟，未通过则阻断；缺少测试用例时给出警告。",
  },
];

const GATE_INFO_MAP: Record<string, ValidationGateInfo> = Object.fromEntries(
  VALIDATION_GATES.map((info) => [info.id, info]),
);

export function validationGateInfo(gate: string): ValidationGateInfo {
  return GATE_INFO_MAP[gate] ?? { id: gate, label: "扩展校验", description: "自定义扩展校验层。" };
}

export function orderedGateEntries(gates: Record<string, string>): Array<[string, string]> {
  const ordered: Array<[string, string]> = [];
  for (const info of VALIDATION_GATES) {
    if (Object.prototype.hasOwnProperty.call(gates, info.id)) ordered.push([info.id, gates[info.id]]);
  }
  for (const [gate, state] of Object.entries(gates)) {
    if (!GATE_INFO_MAP[gate]) ordered.push([gate, state]);
  }
  return ordered;
}

const GATE_STATE_LABELS: Record<string, string> = {
  passed: "通过",
  warned: "有警告",
  blocked: "已阻断",
  skipped: "已跳过",
};

export function gateStateLabel(state: string): string {
  return GATE_STATE_LABELS[state] ?? state;
}
