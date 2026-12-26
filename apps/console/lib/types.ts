export type Page<T> = {
  items: T[];
  nextCursor: string | null;
};

export type Project = {
  id: string;
  name: string;
  description?: string | null;
  status: string;
  draftRevision: number;
  activeReleaseId?: string | null;
  createdAt?: string;
  updatedAt?: string;
};

export type Requirement = {
  id: string;
  projectId: string;
  sourceText: string;
  sourceAttachments?: string[] | null;
  status: string;
  currentSpecVersion?: number | null;
  createdAt?: string;
};

export type ArtifactSummary = {
  id: string;
  kind: string;
  artifactKey: string;
  revisionNo?: number | null;
  digest?: string | null;
  updatedAt?: string;
};

export type ValidationFinding = {
  id: string;
  gate: string;
  code: string;
  severity: string;
  path?: string | null;
  message: string;
  details?: unknown;
};

export type ValidationRun = {
  id: string;
  status: string;
  candidateDigest?: string | null;
  gates?: Record<string, string> | null;
  createdAt?: string;
  findings?: ValidationFinding[];
};

export type AtomicGroup = {
  id: string;
  groupNo: number;
  state: string;
  riskLevel: string;
  reason?: string | null;
};

export type ChangeOperation = {
  id: string;
  seq: number;
  groupId: string;
  artifactId: string;
  op: string;
  path: string;
  value?: unknown;
  preconditions?: unknown;
  state: string;
  createdAt?: string;
};

export type ChangeSetDetail = {
  id: string;
  projectId: string;
  baseRevision: number;
  projectDraftRevision?: number;
  candidateDigest?: string | null;
  origin: string;
  status: string;
  reviewMode: string;
  title?: string | null;
  intent: string;
  atomicGroups: AtomicGroup[];
  operations: ChangeOperation[];
  latestValidation?: ValidationRun | null;
};

export type ApplyResult = {
  revision: number;
  appliedGroups: string[];
  rejectedGroups: string[];
  artifacts: Array<{
    artifactId: string;
    revisionId: string;
    revisionNo: number;
    digest: string;
  }>;
};

export type Problem = {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  code?: string;
  traceId?: string;
  retryable?: boolean;
  details?: unknown;
};

export type ArtifactDetail = ArtifactSummary & {
  projectId: string;
  revisionId: string;
  revisionNo: number;
  digest: string;
  content: Record<string, unknown>;
  createdAt?: string;
};

export type FormFieldSpec = {
  id: string;
  key: string;
  label: string;
  type: string;
  required?: boolean;
  multiple?: boolean;
  placeholder?: string;
  helpText?: string;
  options?: Array<{ value: string; label: string; disabled?: boolean }>;
  validators?: unknown[];
  visibleWhen?: unknown;
  readOnlyWhen?: unknown;
  requiredWhen?: unknown;
};

export type FormSpec = {
  title: string;
  dataEntity: string;
  fields: FormFieldSpec[];
  layout?: { sections: Array<{ id: string; title: string; fieldIds: string[] }> };
};

export type RuleSpec = {
  name: string;
  hitPolicy: string;
  inputs?: Array<{ key: string; label?: string; type?: string }>;
  outputs?: Array<{ key: string; label?: string; type?: string }>;
  rows?: Array<{ id: string; conditions: Array<{ input: string; op: string; value: unknown }>; outcomes: Record<string, unknown> }>;
};

export type ProcessSpec = {
  processKey: string;
  nodes: Array<Record<string, unknown>>;
  flows: Array<Record<string, unknown>>;
  timers?: Array<Record<string, unknown>>;
};

export type FormFieldState = {
  fieldId: string;
  fieldKey: string;
  visible: boolean;
  readOnly: boolean;
  required: boolean;
  errors: string[];
};

export type FormEvaluationResult = {
  valid: boolean;
  fields: FormFieldState[];
};

export type RuleEvaluationResult = {
  hitPolicy: string;
  matchedRowIds: string[];
  outcomes: Array<Record<string, unknown>>;
  conflict: boolean;
};

export type ProcessFinding = {
  gate: string;
  code: string;
  path: string;
  message: string;
};

export type ProcessValidationResult = {
  valid: boolean;
  findings: ProcessFinding[];
};

export type PermissionSpec = {
  roles?: Array<{ id: string; name: string }>;
  grants?: Array<{
    id: string;
    roleId: string;
    resource: { kind: string; id: string };
    actions: string[];
    fieldRules?: Array<{ fieldRef: string; access: string; mask?: string }>;
  }>;
};

export type PermissionEvaluationResult = {
  allowed: boolean;
  matchedGrantIds: string[];
  fieldAccess: Record<string, string>;
  fieldMask: Record<string, string>;
};

export type RoleDefinition = {
  code: string;
  label: string;
  description: string;
  assignableScopes: string[];
  actions: string[];
};

export type RoleAssignment = {
  userId: string;
  roleCode: string;
  roleLabel: string;
  projectId?: string | null;
  grantedBy: string;
  grantedAt?: string;
};

export type DemoIdentity = {
  userId: string;
  roles: string[];
};

export type EffectiveAccess = {
  userId: string;
  projectId?: string | null;
  roles: string[];
  actions: string[];
};

export type Clarification = {
  id: string;
  requirementId: string;
  code?: string;
  question: string;
  impactScore: number;
  options: string[];
  reason?: string | null;
  roundNo: number;
  status: string;
  answer?: string | null;
  assumption?: string | null;
  answeredBy?: string | null;
  answeredAt?: string | null;
  createdAt?: string;
};

export type RequirementAnalysis = {
  requirementId: string;
  goal: string;
  roles: string[];
  forms: string[];
  processes: string[];
  rules: string[];
  attachmentCount: number;
  clarifications: Clarification[];
  generatedAt?: string;
};

export type RequirementAttachment = {
  id: string;
  requirementId: string;
  fileName: string;
  contentType: string;
  sizeBytes: number;
  sha256: string;
  parseStatus: string;
  parseError?: string | null;
  segments: Array<{ locator: string; text: string }>;
  createdAt?: string;
};

export type AppSpecRecord = {
  id: string;
  projectId: string;
  requirementId: string;
  versionNo: number;
  status: string;
  content: {
    apiVersion?: string;
    kind?: string;
    spec?: Record<string, unknown>;
  };
  digest: string;
  confirmedBy?: string | null;
  confirmedAt?: string | null;
  supersededByVersionNo?: number | null;
  createdBy?: string;
  createdAt?: string;
};

export type GenerationTask = {
  id: string;
  planId: string;
  taskKey: string;
  taskNo: number;
  artifactKind: string;
  dependsOn: string[];
  inputRefs: string[];
  expectedArtifactKey: string;
  status: string;
  artifactId?: string | null;
  revisionId?: string | null;
  message?: string | null;
  startedAt?: string | null;
  finishedAt?: string | null;
  createdAt?: string;
};

export type GenerationPlan = {
  id: string;
  projectId: string;
  appSpecId: string;
  appSpecVersionNo: number;
  status: string;
  createdBy: string;
  createdAt?: string;
  updatedAt?: string;
  tasks: GenerationTask[];
};

export type CoverageEvidence = {
  artifactKind: string;
  artifactKey: string;
  pointer: string;
  basis: string;
};

export type RequirementCoverage = {
  requirementRef: string;
  statement: string;
  priority: string;
  status: string;
  evidence: CoverageEvidence[];
};

export type CoverageView = {
  planId: string;
  appSpecId: string;
  appSpecVersionNo: number;
  total: number;
  covered: number;
  assumptionOnly: number;
  uncovered: number;
  requirements: RequirementCoverage[];
};

export type DesignerField = {
  id: string;
  key: string;
  label: string;
  type: string;
  required?: boolean;
  multiple?: boolean;
  placeholder?: string;
  helpText?: string;
  currency?: string;
  min?: string | number;
  max?: string | number;
  minLength?: number;
  maxLength?: number;
  pattern?: string;
  options?: Array<{ value: string; label: string; disabled?: boolean }>;
  validators?: unknown[];
  visibleWhen?: unknown;
  readOnlyWhen?: unknown;
  requiredWhen?: unknown;
  [key: string]: unknown;
};

export type DesignerSection = { id: string; title: string; fieldIds: string[] };

export type DesignerDocument = {
  apiVersion: string;
  kind: string;
  appSpecRef?: string;
  spec: {
    title: string;
    dataEntity: string;
    fields: DesignerField[];
    layout: { sections: DesignerSection[] };
    actions: Array<{ id: string; label: string; kind: string }>;
    [key: string]: unknown;
  };
  [key: string]: unknown;
};

export type DesignerFinding = { gate: string; code: string; path: string; message: string };

export type DesignerAssignment = { kind: string; roleId?: string; userId?: string };
export type DesignerProcessNode = {
  id: string;
  type: string;
  name?: string;
  assignment?: DesignerAssignment;
  approvalMode?: string;
  requiredApprovals?: number;
  formRef?: string;
  defaultFlow?: string;
  [key: string]: unknown;
};
export type DesignerProcessFlow = {
  id: string;
  from: string;
  to: string;
  condition?: unknown;
  [key: string]: unknown;
};
export type DesignerTimer = { id: string; attachedTo: string; duration: string; [key: string]: unknown };
export type DesignerProcessDocument = {
  apiVersion: string;
  kind: string;
  appSpecRef?: string;
  spec: {
    processKey: string;
    nodes: DesignerProcessNode[];
    flows: DesignerProcessFlow[];
    timers?: DesignerTimer[];
    variables?: Array<{ key: string; type: string }>;
    layout?: { direction?: "LR" | "TB"; positions?: Record<string, { x: number; y: number }> };
    [key: string]: unknown;
  };
  [key: string]: unknown;
};

export type DesignerRuleCondition = { input: string; op: string; value?: unknown };
export type DesignerRuleRow = { id: string; conditions: DesignerRuleCondition[]; outcomes: Record<string, unknown> };
export type DesignerRuleDocument = {
  apiVersion: string;
  kind: string;
  appSpecRef?: string;
  spec: {
    name: string;
    hitPolicy: string;
    inputs: Array<{ key: string; label?: string; type: string; fieldRef?: string }>;
    outputs: Array<{ key: string; label?: string; type: string }>;
    rows: DesignerRuleRow[];
  };
};
export type DesignerRuleFinding = { gate: string; code: string; severity: string; path: string; message: string };
export type RuleEvaluationPreview = { hitPolicy: string; matchedRowIds: string[]; outcomes: Record<string, unknown>[]; conflict: boolean };

export type DesignerViewColumn = { fieldRef: string; label: string; format?: string; sortable?: boolean };
export type DesignerViewDocument = {
  apiVersion: string;
  kind: string;
  appSpecRef?: string;
  spec: {
    title: string;
    kind: string;
    dataSource: { entityId: string };
    columns: DesignerViewColumn[];
    filters?: Array<{ id: string; fieldRef: string; label?: string; control?: string }>;
    sort?: Array<{ fieldRef: string; direction: string }>;
    rowActions?: Array<{ id: string; label: string; kind: string }>;
    roleBindings?: Array<{ roleId: string; isDefault?: boolean }>;
  };
};
export type FieldOption = { id: string; key: string; label: string; type: string };
export type RoleOption = { id: string; name: string };
export type RoleFieldAccess = Record<string, Record<string, { access: string; mask?: string | null }>>;
export type ArtifactHistoryView = {
  artifactId: string;
  artifactKey: string;
  kind: string;
  currentRevisionNo: number;
  revisions: Array<{
    revisionNo: number; revisionId: string; digest: string; origin: string;
    sourceChangeSetId?: string | null; createdBy: string; createdAt: string;
    summary: string; changeCount: number; current: boolean;
  }>;
};

export type SemanticDiffChange = {
  changeType: "added" | "removed" | "modified" | "reordered";
  entityType: string;
  entityId: string;
  label: string;
  path: string;
  changedFields: string[];
  before?: unknown;
  after?: unknown;
};
export type SemanticDiffView = {
  changeSetId: string;
  projectId: string;
  baseRevision: number;
  artifacts: Array<{
    artifactId: string;
    artifactKey: string;
    kind: string;
    beforeDigest: string;
    afterDigest: string;
    summary: string;
    changes: SemanticDiffChange[];
  }>;
};
