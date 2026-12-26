/* Generated from contracts/schemas/ir/v0.1/loom-ir.schema.json — do not edit. Run `npm run generate` in contracts/. */

/**
 * Canonical JSON Schema 2020-12 documents for AppSpec, FormDef, ProcessDef, RuleSet, ViewDef, PermissionPolicy and TestCase. Contract version 0.1; generated client types live in apps/console/lib/contracts-ir.generated.ts.
 */
export type LoomAILowCodeIRV01 = AppSpec | FormDef | ProcessDef | RuleSet | ViewDef | PermissionPolicy | TestCase;
export type FieldType =
  "text" | "textarea" | "number" | "currency" | "date" | "select" | "user" | "department" | "attachment";
export type ValueExpr =
  | {
      var: string;
    }
  | {
      lit: unknown;
    };

export interface AppSpec {
  apiVersion: "loom.dev/v1";
  kind: "AppSpec";
  spec: {
    outcome: {
      goal: string;
      kpis?: {
        id: string;
        statement: string;
        measure?: string;
        [k: string]: unknown;
      }[];
      [k: string]: unknown;
    };
    scope: {
      in: string[];
      out: string[];
      [k: string]: unknown;
    };
    /**
     * @minItems 1
     */
    actors: [
      {
        id: string;
        name: string;
        description?: string;
        kind?: "internal" | "external";
        [k: string]: unknown;
      },
      ...{
        id: string;
        name: string;
        description?: string;
        kind?: "internal" | "external";
        [k: string]: unknown;
      }[]
    ];
    data: {
      /**
       * @minItems 1
       */
      entities: [
        {
          id: string;
          name: string;
          /**
           * @minItems 1
           */
          fields: [FieldDef, ...FieldDef[]];
          [k: string]: unknown;
        },
        ...{
          id: string;
          name: string;
          /**
           * @minItems 1
           */
          fields: [FieldDef, ...FieldDef[]];
          [k: string]: unknown;
        }[]
      ];
      [k: string]: unknown;
    };
    process?: {
      id: string;
      name: string;
      summary?: string;
      [k: string]: unknown;
    }[];
    rules?: {
      id: string;
      text: string;
      [k: string]: unknown;
    }[];
    views?: {
      id: string;
      name: string;
      kind: string;
      purpose?: string;
      [k: string]: unknown;
    }[];
    /**
     * @minItems 1
     */
    permissions: [
      {
        id: string;
        roleId: string;
        /**
         * @minItems 1
         */
        actions: [string, ...string[]];
        fieldRefs?: string[];
        rowScope?: "own" | "assigned" | "all";
        [k: string]: unknown;
      },
      ...{
        id: string;
        roleId: string;
        /**
         * @minItems 1
         */
        actions: [string, ...string[]];
        fieldRefs?: string[];
        rowScope?: "own" | "assigned" | "all";
        [k: string]: unknown;
      }[]
    ];
    integrations?: {
      [k: string]: unknown;
    }[];
    /**
     * @minItems 1
     */
    acceptance: [
      {
        id: string;
        statement: string;
        priority: "P0" | "P1" | "P2";
        requirementRef: string;
        [k: string]: unknown;
      },
      ...{
        id: string;
        statement: string;
        priority: "P0" | "P1" | "P2";
        requirementRef: string;
        [k: string]: unknown;
      }[]
    ];
    assumptions?: {
      id: string;
      text: string;
      status: "open" | "accepted" | "rejected";
      acceptedBy?: string;
      acceptedAt?: string;
      clarificationRef?: string;
      [k: string]: unknown;
    }[];
    openIssues?: {
      id: string;
      question: string;
      clarificationId?: string;
      blocking?: boolean;
      [k: string]: unknown;
    }[];
    requirementRef?: string;
    requirementId?: string;
    [k: string]: unknown;
  };
  [k: string]: unknown;
}
export interface FieldDef {
  id: string;
  key: string;
  label: string;
  type: FieldType;
  required?: boolean;
  multiple?: boolean;
  placeholder?: string;
  helpText?: string;
  currency?: string;
  min?: number | string;
  max?: number | string;
  minLength?: number;
  maxLength?: number;
  pattern?: string;
  options?: Option[];
  validators?: Validator[];
  visibleWhen?: ConditionExpr;
  readOnlyWhen?: ConditionExpr;
  requiredWhen?: ConditionExpr;
  provenance?: Provenance;
  [k: string]: unknown;
}
export interface Option {
  value: string;
  label: string;
  disabled?: boolean;
  [k: string]: unknown;
}
export interface Validator {
  id: string;
  expr?: ConditionExpr;
  ruleRef?: string;
  message?: string;
  code?: string;
  provenance?: Provenance;
  [k: string]: unknown;
}
export interface ConditionExpr {
  op: "eq" | "ne" | "gt" | "gte" | "lt" | "lte" | "in" | "isNull" | "notNull" | "and" | "or" | "not";
  left?: ValueExpr;
  right?: ValueExpr;
  value?: ValueExpr;
  values?: unknown[];
  /**
   * @minItems 2
   */
  args?: [ConditionExpr, ConditionExpr, ...ConditionExpr[]];
  arg?: ConditionExpr;
  [k: string]: unknown;
}
export interface Provenance {
  /**
   * @minItems 1
   */
  requirementRefs: [string, ...string[]];
  basis: "explicit" | "inferred" | "assumption" | "template" | "manual";
  assumptionRefs?: string[];
  evidenceRefs?: {
    [k: string]: unknown;
  }[];
  sourceAppSpec?: string;
  changeSetId?: string;
  agentRunId?: string;
  [k: string]: unknown;
}
export interface FormDef {
  apiVersion: "loom.dev/v1";
  kind: "FormDef";
  appSpecRef: string;
  spec: {
    title: string;
    dataEntity: string;
    /**
     * @minItems 1
     */
    fields: [FieldDef, ...FieldDef[]];
    layout: {
      /**
       * @minItems 1
       */
      sections: [
        {
          id: string;
          title: string;
          /**
           * @minItems 1
           */
          fieldIds: [string, ...string[]];
          [k: string]: unknown;
        },
        ...{
          id: string;
          title: string;
          /**
           * @minItems 1
           */
          fieldIds: [string, ...string[]];
          [k: string]: unknown;
        }[]
      ];
      [k: string]: unknown;
    };
    /**
     * @minItems 1
     */
    actions: [
      {
        id: string;
        label: string;
        kind: "submit" | "save" | "withdraw";
        [k: string]: unknown;
      },
      ...{
        id: string;
        label: string;
        kind: "submit" | "save" | "withdraw";
        [k: string]: unknown;
      }[]
    ];
    permissionPolicyRefs?: string[];
    [k: string]: unknown;
  };
  provenance?: Provenance;
  [k: string]: unknown;
}
export interface ProcessDef {
  apiVersion: "loom.dev/v1";
  kind: "ProcessDef";
  appSpecRef: string;
  spec: {
    processKey: string;
    /**
     * @minItems 2
     * @maxItems 15
     */
    nodes:
      | [ProcessNode, ProcessNode]
      | [ProcessNode, ProcessNode, ProcessNode]
      | [ProcessNode, ProcessNode, ProcessNode, ProcessNode]
      | [ProcessNode, ProcessNode, ProcessNode, ProcessNode, ProcessNode]
      | [ProcessNode, ProcessNode, ProcessNode, ProcessNode, ProcessNode, ProcessNode]
      | [ProcessNode, ProcessNode, ProcessNode, ProcessNode, ProcessNode, ProcessNode, ProcessNode]
      | [ProcessNode, ProcessNode, ProcessNode, ProcessNode, ProcessNode, ProcessNode, ProcessNode, ProcessNode]
      | [
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode
        ]
      | [
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode
        ]
      | [
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode
        ]
      | [
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode
        ]
      | [
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode
        ]
      | [
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode
        ]
      | [
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode,
          ProcessNode
        ];
    /**
     * @minItems 2
     */
    flows: [
      {
        id: string;
        from: string;
        to: string;
        condition?: ConditionExpr;
        [k: string]: unknown;
      },
      {
        id: string;
        from: string;
        to: string;
        condition?: ConditionExpr;
        [k: string]: unknown;
      },
      ...{
        id: string;
        from: string;
        to: string;
        condition?: ConditionExpr;
        [k: string]: unknown;
      }[]
    ];
    timers?: {
      id: string;
      attachedTo: string;
      duration: string;
      [k: string]: unknown;
    }[];
    variables?: {
      key: string;
      type:
        | "text"
        | "textarea"
        | "number"
        | "currency"
        | "date"
        | "select"
        | "user"
        | "department"
        | "attachment"
        | "boolean";
      initial?: unknown;
      [k: string]: unknown;
    }[];
    /**
     * Optional designer canvas layout; coordinates only affect visual placement.
     */
    layout?: {
      direction?: "LR" | "TB";
      positions?: {
        [k: string]: {
          x: number;
          y: number;
        };
      };
    };
    [k: string]: unknown;
  };
  provenance?: Provenance;
  [k: string]: unknown;
}
export interface ProcessNode {
  id: string;
  type: "startEvent" | "endEvent" | "userTask" | "exclusiveGateway";
  name?: string;
  assignment?: Assignment;
  formRef?: string;
  defaultFlow?: string;
  [k: string]: unknown;
}
export interface Assignment {
  kind: "user" | "role" | "initiator";
  userId?: string;
  roleId?: string;
  [k: string]: unknown;
}
export interface RuleSet {
  apiVersion: "loom.dev/v1";
  kind: "RuleSet";
  appSpecRef: string;
  spec: {
    name: string;
    hitPolicy: "unique" | "first" | "collect";
    /**
     * @minItems 1
     */
    inputs: [
      {
        key: string;
        label?: string;
        type:
          | "text"
          | "textarea"
          | "number"
          | "currency"
          | "date"
          | "select"
          | "user"
          | "department"
          | "attachment"
          | "boolean";
        fieldRef?: string;
        [k: string]: unknown;
      },
      ...{
        key: string;
        label?: string;
        type:
          | "text"
          | "textarea"
          | "number"
          | "currency"
          | "date"
          | "select"
          | "user"
          | "department"
          | "attachment"
          | "boolean";
        fieldRef?: string;
        [k: string]: unknown;
      }[]
    ];
    /**
     * @minItems 1
     */
    outputs: [
      {
        key: string;
        label?: string;
        type:
          | "text"
          | "textarea"
          | "number"
          | "currency"
          | "date"
          | "select"
          | "user"
          | "department"
          | "attachment"
          | "boolean";
        [k: string]: unknown;
      },
      ...{
        key: string;
        label?: string;
        type:
          | "text"
          | "textarea"
          | "number"
          | "currency"
          | "date"
          | "select"
          | "user"
          | "department"
          | "attachment"
          | "boolean";
        [k: string]: unknown;
      }[]
    ];
    rows: {
      id: string;
      conditions: {
        input: string;
        op: "eq" | "ne" | "gt" | "gte" | "lt" | "lte" | "in" | "isNull" | "notNull";
        value?: unknown;
        [k: string]: unknown;
      }[];
      outcomes: {
        [k: string]: unknown;
      };
      [k: string]: unknown;
    }[];
    [k: string]: unknown;
  };
  provenance?: Provenance;
  [k: string]: unknown;
}
export interface ViewDef {
  apiVersion: "loom.dev/v1";
  kind: "ViewDef";
  appSpecRef: string;
  spec: {
    title: string;
    kind: string;
    dataSource: {
      entityId: string;
      [k: string]: unknown;
    };
    /**
     * @minItems 1
     */
    columns: [
      {
        fieldRef: string;
        label: string;
        format?: string;
        sortable?: boolean;
        [k: string]: unknown;
      },
      ...{
        fieldRef: string;
        label: string;
        format?: string;
        sortable?: boolean;
        [k: string]: unknown;
      }[]
    ];
    filters?: {
      id: string;
      fieldRef: string;
      label?: string;
      control?: string;
      [k: string]: unknown;
    }[];
    sort?: {
      fieldRef: string;
      direction: "asc" | "desc";
      [k: string]: unknown;
    }[];
    rowActions?: {
      [k: string]: unknown;
    }[];
    roleBindings?: {
      roleId: string;
      isDefault?: boolean;
      [k: string]: unknown;
    }[];
    [k: string]: unknown;
  };
  provenance?: Provenance;
  [k: string]: unknown;
}
export interface PermissionPolicy {
  apiVersion: "loom.dev/v1";
  kind: "PermissionPolicy";
  appSpecRef: string;
  spec: {
    /**
     * @minItems 1
     */
    roles: [
      {
        id: string;
        name: string;
        [k: string]: unknown;
      },
      ...{
        id: string;
        name: string;
        [k: string]: unknown;
      }[]
    ];
    /**
     * @minItems 1
     */
    grants: [
      {
        id: string;
        roleId: string;
        resource: {
          kind: "entity" | "view" | "process" | "field" | "fieldGroup" | "task";
          id?: string;
          [k: string]: unknown;
        };
        /**
         * @minItems 1
         */
        actions: [
          "read" | "create" | "update" | "delete" | "submit" | "approve" | "export",
          ...("read" | "create" | "update" | "delete" | "submit" | "approve" | "export")[]
        ];
        fieldRules?: {
          fieldRef: string;
          access: "read" | "write" | "none";
          mask?: string;
          [k: string]: unknown;
        }[];
        rowFilter?: ConditionExpr;
        [k: string]: unknown;
      },
      ...{
        id: string;
        roleId: string;
        resource: {
          kind: "entity" | "view" | "process" | "field" | "fieldGroup" | "task";
          id?: string;
          [k: string]: unknown;
        };
        /**
         * @minItems 1
         */
        actions: [
          "read" | "create" | "update" | "delete" | "submit" | "approve" | "export",
          ...("read" | "create" | "update" | "delete" | "submit" | "approve" | "export")[]
        ];
        fieldRules?: {
          fieldRef: string;
          access: "read" | "write" | "none";
          mask?: string;
          [k: string]: unknown;
        }[];
        rowFilter?: ConditionExpr;
        [k: string]: unknown;
      }[]
    ];
    [k: string]: unknown;
  };
  provenance?: Provenance;
  [k: string]: unknown;
}
export interface TestCase {
  apiVersion: "loom.dev/v1";
  kind: "TestCase";
  appSpecRef: string;
  spec: {
    id: string;
    name: string;
    kind: "normal" | "boundary" | "exception" | "permission";
    /**
     * @minItems 1
     */
    requirementRefs: [string, ...string[]];
    identity: {
      userId: string;
      /**
       * @minItems 1
       */
      roleIds: [string, ...string[]];
      [k: string]: unknown;
    };
    input: {
      [k: string]: unknown;
    };
    clock?: string;
    /**
     * @minItems 1
     */
    steps: [
      {
        action: "submitForm" | "approveTask" | "advanceTime" | "expectTask";
        formRef?: string;
        nodeId?: string;
        taskId?: string;
        data?: {
          [k: string]: unknown;
        };
        advanceTime?: string;
        [k: string]: unknown;
      },
      ...{
        action: "submitForm" | "approveTask" | "advanceTime" | "expectTask";
        formRef?: string;
        nodeId?: string;
        taskId?: string;
        data?: {
          [k: string]: unknown;
        };
        advanceTime?: string;
        [k: string]: unknown;
      }[]
    ];
    expect: {
      outcomes?: {
        [k: string]: unknown;
      };
      findings?: {
        [k: string]: unknown;
      }[];
      tasks?: {
        [k: string]: unknown;
      }[];
      [k: string]: unknown;
    };
    [k: string]: unknown;
  };
  provenance?: Provenance;
  [k: string]: unknown;
}
