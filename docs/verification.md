# Verification log

Generated on 2026-12-20; updated for v0.21.5 builder data visibility & home create gating (2026-12-23).

## Commands run

```bash
cd services/control
gradle-8.14.3 --no-daemon clean build
# BUILD SUCCESSFUL, 50 tests / 0 failures
# JsonPatch (3), CanonicalJson (1), ConditionEvaluator (3), RuleSetEvaluator (3),
# ProcessGraphValidator (3), PermissionEvaluator (2), FormRuntimeService (2),
# AccessService (5), RequirementAnalyzer (3), AppSpecDraftFactory (2),
# ArtifactSynthesizer (2), FormDesignValidator (2), ProcessDesignValidator (2),
# SemanticDiffEngine (1), EngineAdapterService (4), DataRedactor (2), EvaluationBaseline (2),
# ProcessSimulationService (2), RuleDesignValidator (3), AccessService grant helper (1), TenantGuardListener (2)

cd apps/console
npm ci
npx tsc --noEmit
npm run build
# Compiled successfully; / dynamic, /projects/[projectId] dynamic,
# /change-sets/[changeSetId] dynamic, /projects/[projectId]/studio dynamic,
# /_not-found static
```

## MySQL integration smoke (2026-12-20)

Docker Desktop was started and a local MySQL image was available (`mysql:latest`,
MySQL 9.1.0). The target baseline remains MySQL 8.4 LTS; the compose file uses
`mysql:8.4`. Because Docker Hub credential lookup failed, this smoke used the
local 9.1 image with a host-backed data directory.

- Flyway applied V1 + V2 successfully to an empty database. During this step
  two real MySQL reserved-word bugs were found and fixed: table `` `release` ``
  and column `` `condition` `` (quoted in DDL).
- Schema after migration: 22 core tables + 20 lowcode projection tables + Flyway
  history = 43 tables in `information_schema.tables`.
- Seed loaded; GET /v1/projects, /artifacts, /change-sets returned the demo rows.
- POST validate returned a `warned` ValidationRun with candidateDigest; POST
  apply with If-Match "rev-0" returned 200 `revision:1`, appended
  artifact_revision rev 2, changed `/spec/title`, and left rev 1 readable with
  the old title. Project draft_revision became 1; one `changeset.applied`
  outbox row and one audit row were written.
- Replaying the same apply after the move returned 409 VERSION_CONFLICT with
  base/current details.
- A second create → validate → apply cycle from `rev-1` to `rev-2` succeeded.
- POST /v1/projects and POST /v1/projects/{id}/requirements succeeded (201, UUIDv7 ids).
- A create with a missing JSON Pointer reached validate and returned `blocked` with G0 blocked / finding inserted; its ChangeSet stayed non-applicable.
- Next.js server pages `/`、`/projects/[id]` and `/change-sets/[id]` rendered
  against the API (HTTP 200; project, artifact and ChangeSet content present).


## Phase 1 low-code runtime smoke (2026-12-20)

After the same fresh MySQL 9.1 container + Flyway V1/V2 run, the extended seed
loaded 6 low-code artifacts: FormDef, RuleSet, ProcessDef, ViewDef,
PermissionPolicy and TestCase.

- Form evaluate 48000.00 / goods -> 200 `valid:true`; empty values -> invalid
  with REQUIRED:amount and REQUIRED:expenseType; amount 0.00 -> invalid with
  the validator message “金额必须大于 0”.
- Rule evaluate 50000.00 -> unique, row.gm.01, `requiresGm:true`; 100.00 ->
  row.gm.02, `requiresGm:false`. unique conflict behaviour is covered by unit test.
- Process validate -> 200 `valid:true`, no findings (graph nodes, default flow,
  reachability, timer, formRef checked).
- Permission check: role.purchase_specialist + read + record.submitter == actor.id
  -> allowed, matched grant.claim.read with fieldAccess amount=read and type=write;
  changing the record submitter -> allowed:false.
- `/projects/[id]/studio` server-rendered HTTP 200 against the API and contains
  the workbench, FormDef, RuleSet, ProcessDef and Permission sections.
- POST through the Next.js rewrite `/api/lowcode/rules/{id}/evaluate` with
  amount 100.00 returned row.gm.02 / requiresGm:false, so the console proxy
  reaches the new endpoints.



## Engineering baseline v0.3.0 (2026-12-21)

- New root entry: `make verify` (same as `node scripts/verify.mjs`) ran
  successfully in this session: 17 backend tests, `npm ci` (32 packages,
  0 audit vulnerabilities), `npm run typecheck`, `next build`, and
  `docker compose config --quiet`.
- The local Gradle wrapper distribution was network-blocked in one shell, so
  the run used `GRADLE_CMD=/tmp/gradle-8.14.3/bin/gradle` and JDK 24 (code
  target stays Java 21); Node was 22.12.0. The wrapper later built/tested
  successfully with its cached distribution.
- `docker-compose.yml` now has healthchecks for control (bash `/dev/tcp`) and
  console (Node fetch), waits for dependency health, and supports the
  `LOOM_*_PORT` / `LOOM_MYSQL_IMAGE` variables from `.env.example`.
- Added `.dockerignore` files, `.editorconfig`, `.nvmrc`, `CONTRIBUTING.md`,
  and CI now runs the same `verify` entry plus a separate Compose config job.
- Full `make demo` / Docker image build was not rerun in this round; the MySQL
  smoke from the previous round used a cached mysql:latest container directly.
  `docker compose config --quiet` was verified.



## Platform roles & permissions smoke — v0.4.0 (2026-12-21)

- Fresh MySQL 9.1 container: Flyway V1 + V2 + V3 applied (3 migrations),
  control schema now 16 tables (`platform_role_assignment`,
  `project_role_assignment` added). V3 seed loaded 2 tenant assignments and 5
  project assignments.
- GET `/v1/access/catalog` -> 7 roles; GET `/v1/access/me?projectId=...` for the
  demo actor -> roles `platform_admin` + `app_owner`, 22 actions including
  `role.assign` but not `release.approve` by default.
- GET `/v1/access/assignments` -> tenant: platform_admin/auditor; project:
  app_owner/builder/business_owner/release_approver/runtime_user.
- POST `/v1/access/evaluate` release_approver with a different submittedBy ->
  allowed=true; same submittedBy -> allowed=false + SOD_APPLICANT_APPROVER.
- POST assignment builder for a new user -> 204; DELETE -> 204; 1
  `access.role.granted` + 1 `access.role.revoked` audit row.
- Unknown platform role (application role `role.purchase_specialist`) -> 422
  UNKNOWN_ROLE; revoking the last platform_admin -> 409 LAST_PLATFORM_ADMIN;
  unknown action -> 400 UNKNOWN_ACTION.
- `apps/console` `next build` includes `/projects/[projectId]/access`; page
  server-rendered 200 via the running API. `AccessServiceTest` adds 5 tests
  (22 backend tests total, all passing).



## FR-01 requirement intake & AppSpec smoke — v0.5.0 (2026-12-21)

- Fresh MySQL 9.1 container: Flyway V1 + V2 + V3 + V4 applied (4 migrations);
  requirement_clarification metadata + requirement_attachment table created.
- Created requirement `采购付款需要在线申请与分级审批。金额超过五万元需总经理审批，部门经理先审。`
  -> 201, immediately `clarifying` with 3 open clarifications:
  approval_chain (impact 90), approval_threshold (80), attachment_required (60).
- Generated AppSpec v1 -> draft with 3 openIssues; POST confirm -> 409
  OPEN_CLARIFICATIONS.
- Resolved clarifications with modes answer / answer / assume; generated AppSpec
  v2 -> openIssues 0, assumptions 1, process summary contains 50,000.00; confirm
  -> 200 confirmed, confirmedBy/confirmedAt set; requirement status confirmed,
  currentSpecVersion 2. PUT on confirmed -> 409 APPSPEC_IMMUTABLE.
- Generated v3, edited outcome.goal with PUT, confirmed -> 200; v2 became
  superseded with supersededByVersionNo 3; requirement currentSpecVersion 3.
  Confirming stale v1 -> 409 OPEN_ISSUES.
- Attachment uploads to the requirement: TXT parsed (3 line segments), DOCX
  parsed (3 paragraph segments), PDF parsed (31 page segments, locator page:2
  first text page); GET `/v1/attachments/{id}/content` -> 200 with text/plain.
  Analysis attachmentCount = 3.
- Bad requirement input: 3 chars -> 400 validation; 2001 chars -> 400; pure
  punctuation -> 422 REQUIREMENT_MEANINGLESS.
- Console `/requirements/[id]` SSR 200 (108 KB) with recognition summary,
  clarification inbox, AppSpec editor and attachments. `next build` includes
  `/requirements/[requirementId]`.
- Unit tests total 27, all passing (RequirementAnalyzer 3, AppSpecDraftFactory 2).



## FR-02 generation plan & coverage smoke — v0.6.0 (2026-12-21)

- Fresh MySQL 9.1 container: Flyway V1–V5 applied (5 migrations). Generated
  artifacts via `origin=agent`, initial revision 1.
- Built requirement → clarified → confirmed AppSpec v1 → generation plan.
  Plan creation before confirm -> 409 APPSPEC_NOT_CONFIRMED.
- Plan tasks (6, in dependency order): permission, rule, form, process,
  view_my, view_todo; form depends permission+rule, process depends form+rule,
  views depend form+permission. Run -> all complete; rerun -> completed
  (idempotent). Artifact keys: perm.application, rule.application,
  form.application, process.application, view.application.my,
  view.application.todo.
- Existing ProcessGraphValidator accepted the generated ProcessDef (valid=true
  no findings); generated FormDef evaluated valid for amount=50000.00 with
  reason + attachment; generated RuleSet matched row.amount.gte ->
  requiresGm=true; generated PermissionPolicy allowed applicant submit with
  field write access.
- Coverage endpoint -> total 1 / covered 1 / assumptionOnly 0 / uncovered 0,
  37 provenance evidence entries over all six artifacts (artifactKey, JSON
  pointer, basis). Top-level and field/node/row/column/grant provenance present;
  requirementRefs from AppSpec.acceptance.
- Console `/generation-plans/[planId]` SSR 200 after plan run (tasks,
  dependencies, coverage and evidence visible); `next build` lists the route.
- Tests: ArtifactSynthesizerTest adds 2 tests (29 backend tests total): task DAG
  topological order + form/rule/process/permission provenance and validator
  compatibility.



## FR-03-01 form designer smoke — v0.7.0 (2026-12-21)

- `POST /v1/lowcode/forms/validate` accepted the seed FormDef; a duplicate field
  id produced findings FORM_FIELD_ID_DUPLICATE + FORM_LAYOUT_FIELD_UNKNOWN.
- Designer-style candidate: added field.note to fields+section, changed title;
  change set create -> validate -> apply with base rev 0 returned revision 1;
  artifact then showed rev 2 and fields [amount, expenseType, note], with
  applied title. This confirms the designer persists only through ChangeSet/H2.
- Console build adds `/designer/forms/[artifactId]`; SSR page 200 contains
  designer toolbar, field properties, live preview and “提交候选变更” while
  rendering the updated form (rev 2).
- Unit tests total 31 (FormDesignValidator adds 2). No browser automation was
  used for drag/click interactions; DOM interactions are typechecked but the
  API flows they call were exercised directly.



## FR-03-02 process designer smoke — v0.8.0 (2026-12-21)

- `POST /v1/lowcode/processes/validate?projectId=...` accepted the seed
  ProcessDef; changing a flow condition variable to `form.noSuchField` returned
  false with `FLOW_CONDITION_VAR_UNKNOWN` at /spec/flows/2/condition/left.
- Changed manager approval name and SLA duration PT24H -> PT48H in a designer
  payload; validated; created ChangeSet with `replace /spec`; validate; apply
  with If-Match rev-0 -> revision 1. Artifact revision became 2 and contained
  the new node name / timer.
- Console build includes `/designer/processes/[artifactId]`; SSR page 200
  contains process canvas, list view, properties, live validation and
  “提交候选变更”. Interactions (drag, connect mode, JSON edit) are typechecked
  and their API endpoints exercised directly; no browser automation.
- Tests total 33 (ProcessDesignValidator adds 2: condition variable source).
- Delivery includes existing G0/G1 graph checks plus designer G2 variable-source
  check; notifications are not in the v1 ProcessDef IR.



## Contracts & IR v0.1 gate — v0.9.0 (2026-12-22)

- Added JSON Schema 2020-12 `contracts/schemas/ir/v0.1/loom-ir.schema.json`:
  7 root kinds (AppSpec, FormDef, ProcessDef, RuleSet, ViewDef,
  PermissionPolicy, TestCase), 17 `$defs`, plus seven kind wrappers.
- Added 7 valid IR fixtures (six derived from demo seed content + AppSpec
  contract sample) and one negative fixture. Ajv validation: 7/7 valid,
  invalid-formdef rejected. OpenAPI 3.1 has 48 operations / 45 schemas,
  including IRDocument envelope; all local `$ref`s resolve.
- Added contract npm tooling: `npm ci`, `npm run verify` (fixtures, refs,
  codegen drift, diff). `generate` writes IR TS (17,168 chars) and
  OpenAPI TS (69,406 chars) under apps/console/lib; console tsc passes.
- Contract diff: compared against contract-lock.json (48 ops, 7 kinds);
  no differences after acceptance. Injecting a new required `FormDef` field
  gave exit 1 and BREAKING (`newly required contractTestRequired`);
  restoring the schema returned to OK.
- `make verify` now runs the contracts gate as step 5/6; root README and
  contracts/README document schema scope, codegen and accept process.
- No database migration or backend behavior change in this slice.



## Platform baseline — v0.10.0 (2026-12-22)

- Fresh MySQL 9.1: Flyway V1–V6 (V6 adds agent_scope, model_gateway_policy,
  evaluation_run). `clean build` → 50 tests.
- Semantic diff on seeded ChangeSet returned `modified property /spec/title`
  (before 采购付款申请, after 采购付款申请（修订）); unit test confirms field
  label rename stays `modified` on the same field.id, added field is added,
  no remove+add.
- Engine Adapter registry lists 6 engines. Form validate/compile/simulate
  worked; simulate went through FormRuntimeService and returned dryRun=true;
  rule simulate matched row.gm.01 with requiresGm=true. `X-Trace-Id:
  trace-engine-001` echoed in header and validation result; unknown engine
  returned 422 ENGINE_NOT_SUPPORTED with trace.
- Model gateway default policy: public request routed external-approved with
  email/phone/bank masked; sensitive blocked external, fell back local-safe
  (`fallbackUsed=true`); restricted + local unavailable became manualOnly
  NO_ELIGIBLE_PROVIDER. Tenant admin PUT policy persisted (policyVersion
  smoke-v1) and emitted audit.
- 30-case baseline loaded: 8 requirement, 6 form, 5 process, 4 rule, 3 view,
  2 permission, 1 testcase, 1 release-check; 4 safety and 11 critical.
  Deterministic keyword run with synthetic outputs gave 30/30, score 1.0,
  gatePassed=true; empty outputs got 400; missing output run gatePassed=false
  (criticalFailed=11, safetyFailed=4); runs persisted.
- Agent scope: create returned active; authorize project.read/artifact.edit
  ALLOWED, release.approve denied AGENT_PRODUCTION_WRITE_FORBIDDEN, ungranted
  action SCOPE_CAPABILITY_MISSING; revoke → SCOPE_REVOKED; audit filter found
  agent_scope.created events. A foreign-tenant project inserted directly in
  MySQL returned 404 from this tenant's GET (tenant-scoped SQL).
- Releases (demo project): create v1 digest cc00864d...; staging before dev →
  PROMOTION_ORDER; prod without approver → APPROVER_REQUIRED; self approver →
  SOD_APPLICANT_APPROVER; independent ...0005 → active. Created v2, promoted
  dev/staging/prod, rollback returned v1 active; project.active_release_id
  was v1, v2/deployment were rolled_back, 9 release audit events.
- Second reference app (leave-request) imported into a new project via
  `/reference-apps/import`: 6 manual artifacts, all pass IR schema (contracts
  verify now validates 14 reference-app docs). Assigned ...0005
  release_approver then promoted leave v1 dev→staging→prod (approved) and
  v2→rollback to v1; project activeReleaseId back to v1.
- `contracts` regenerated: 70 OpenAPI operations / 71 schemas; snapshot
  accepted; `make verify` final run covers 50 tests, console tsc/build,
  contracts gate and compose config.
- New endpoint contract + generated client types are in OpenAPI and
  contracts-openapi.generated.ts; root README documents scope and boundaries.
- No real model/provider network call, no credentials; model gateway is a
  routing/redaction preview. Release smoke uses direct API, no UI.



## FR-04-01/02 layered validation & simulation — v0.11.0 (2026-12-22)

- Fresh MySQL 9.1: Flyway V1–V7. `clean build` → 50 tests.
- `POST /v1/test-cases/{testcaseArtifactId}/simulate` on seed
  `test.amount.threshold` returned status passed, dryRun=true, requiresGm=true,
  manager_approval task dueAt 2026-01-02T00:00:00Z, no findings; runId/digests
  deterministic. One `control.test_simulation_run` row persisted.
- Seeded ChangeSet validate now produces all gates passed and zero findings
  (G0/G1/G2/G3/G4 = passed); apply with passed status succeeded (draft rev 1,
  form title 采购付款申请（修订）).
- Negative cases each blocked the right gate and persisted finding rows:
  - G0 form field type bogus → FORM_FIELD_TYPE_UNKNOWN
  - G1 missing permission policy ref → FORM_PERMISSION_REF_UNKNOWN
  - G2 unknown flow condition variable → FLOW_CONDITION_VAR_UNKNOWN
  - G3 view role binding unknown → VIEW_ROLE_UNKNOWN
  - G4 expectTask count altered to 2 → TEST_CASE_FAILED
- Detail GET returns latestValidation.findings; ChangeSet page now renders gate
  statuses and findings.
- ProcessSimulationService unit tests: seed boundary simulation passes with
  identity + clock + rule outcome + timer dueAt; empty roleIds and approveTask
  produces TEST_ACTOR_UNAUTHORIZED.
- Contract: regenerated types/base; 71 operations / 74 schemas; accepted lock.
- Not implemented: LLM/acceptance-scale TestCase generation, Flowable runtime,
  real notification/SLA, G5 release gate; simulation is deterministic in-memory
  and dry-run.



## FR-03 visual tuning & semantic review — v0.12.0 (2026-12-22)

- Fresh MySQL 9.1: Flyway V1–V9. `clean build` → 50 tests.
- RuleDesignValidator unit tests: seed rule valid; duplicate input column and
  contradictory bounds / empty conditions produce findings. Candidate sample
  endpoint on seed amount=50000 returned rows [row.gm.01] with requiresGm=true.
- History initial: 1 revision "initial revision". After applying seeded
  ChangeSet: 2 revisions (rev 2 current manual modified=1 with source
  ChangeSet, rev 1 initial). GET revisions endpoint returns origin/actor/time.
- Local suggestion on `/spec/fields/field.expense.type` instruction 非必填:
  201 open, operation replace /spec/fields/1/required false, before [true],
  after [false]. After applying seed ChangeSet, old suggestion GET became
  stale (digests differ) and accept returned 409 SUGGESTION_NOT_OPEN.
  After rev 2, a fresh suggestion was accepted into a new ChangeSet and its
  validate result passed G0–G4.
- Element lock on `/spec/fields/0` returned 201. A new ChangeSet targeting
  `/spec/fields/0/label` was rejected at create with 409 OBJECT_LOCKED.
  Existing candidate revalidated under the lock → blocked with G3
  OBJECT_LOCKED. Unlock then validate → passed. Audit shows lock.created,
  lock.released, local_suggestion.created/accepted, changeset.applied.
- Important smoke sequence note: an earlier lock probe targeted an unrelated
  title path and correctly was not blocked; it was a test setup mistake, not
  success. The overwrite path was then re-tested with the field path.
- UI typecheck passes for FormDesigner/ProcessDesigner/RuleDesigner/ViewDesigner
  with undo/redo/local autosave, LockPanel, LocalSuggestionPanel; new routes
  /designer/rules/[artifactId], /designer/views/[artifactId], /history/[artifactId];
  ChangeSet page renders semantic diff and G0–G4 findings.
- Contract: 81 operations / 84 schemas after rule, history, lock,
  suggestion endpoints; generated types and accepted lock regenerated.
- Not implemented: server-side undo of an applied agent atomic group; local
  autosave is browser-only; deterministic suggestion intent set is limited;
  no real OIDC/multi-device collaboration.



## FR-04-03~06 / FR-05 / FR-06-04 — v0.13.0 (2026-12-22)

- Fresh MySQL 9.1: Flyway V1–V11; `clean build` 50 tests. No new DB
  migration broke engine/form/process simulation.
- Evaluation set `expense-baseline-30/v1` created from the 30 baseline samples
  (30 samples, 11 critical, 4 safety): first run 30/30 gatePassed, missing
  EVAL-001 run got passed=29, criticalFailed=1, gatePassed=false,
  regressionBlocked=true against the last passing baseline, then a good run
  returned gatePassed=true.
- Preflight for release v1 after simulated test + applied seed ChangeSet +
  confirmed AppSpec inserted: all 7 checks passed (SPEC_CONFIRMED,
  OPEN_ATOMIC_GROUPS, BLOCKED_VALIDATION, P0_TEST_RESULTS,
  RELEASE_APPROVER_PRESENT, EVALUATION_REGRESSION, ROLLBACK_POINT).
  staging-before-dev still PROMOTION_ORDER; prod promotion with
  trafficPercent=10 went canary; traffic 50→100 became active.
- Release v2 preflight passed; prod canary 20 then health errorRate .2 >
  threshold .05 auto-paused; /traffic 100 resumed; /rollback with
  independent approver returned previous v1 active; v2 rolled_back. Preflight
  was required for prod promotion.
- Instance policy: after v1 active, created 2 eligible instances and 1 ghost
  node instance, all bound releaseVersion 1. Preflight to v2: eligible 2 /
  ineligible 1 with CURRENT_NODE_NOT_IN_TARGET; execute migrated only eligible
  to releaseVersion 2, ghost stayed 1; second execute 409
  MIGRATION_ALREADY_EXECUTED.
- Runtime assistant:
  - field suggestion returned expenseType suggestedValue goods from first
    enabled option with needsConfirmation=true and FormDef path citation,
    filtered by PermissionPolicy read access;
  - task_summary returned summary/timeline/noAnomalyStatement "未发现异常",
    aiGenerated=true and instance citation;
  - answer returned 采购付款管理办法 第五章 5.2 条 citation with effectiveDate;
    unknown question returned "未找到可引用依据" + insufficientEvidence=true;
  - next_action with manager role returned open_current_task;
  - feedback inaccurate→helpful updated same id, DELETE 204;
  - unavailableProviders local-safe returned degraded=true message
    "辅助暂不可用，仍可手工办理" and suggestionId null.
- Contract: 101 OpenAPI operations / 101 schemas; generated types accepted.
  New endpoints: release preflight/traffic/pause/health, instances,
  instance-migrations, assistant suggestions/feedback, evaluation-sets/runs.
- Boundaries: deterministic rule-based assistant, not LLM; static 3 policy
  citations; canary is state/percent not real traffic routing; health is
  caller-reported; in-flight instance record is lightweight (no Flowable).



## Unified identity & permission interception — v0.14.0 (2026-12-22)

- Fresh MySQL 9.1: Flyway V1–V12. `clean build` → 50 tests. App started with
  `LOOM_IDENTITY_REQUIRE_AUTH=true`.
- Without token: GET /v1/health 200; GET /v1/projects 401 UNAUTHENTICATED with
  Problem Details traceId. Invalid bearer 401 AUTH_TOKEN_INVALID. Revoked
  session token 401 AUTH_TOKEN_INVALID. Admin `GET /v1/auth/me` returned correct
  tenantId/userId + authMode session.
- POST /v1/auth/demo-sessions issued tokens for all six seed personas
  (admin, builder, business_owner, release_approver, auditor, runtime_user).
  GET /v1/auth/demo-identities listed active role codes. Only hashes are stored
  in `identity_session`.
- Role matrix with real project: project.read allowed for admin/builder/
  business_owner/approver/auditor, denied runtime_user 403 POLICY_DENIED.
  GET instances allowed admin/runtime_user, denied builder 404 (masked).
  Builder could create a lock (201), business_owner denied 404; builder created
  a ChangeSet 202, business_owner denied 404; auditor read access.denied audit
  events 200, builder denied 404. Four denied actions produced access.denied
  audit rows with route/method/reason details.
- No-token compatibility mode remains documented (require-auth=false uses the
  configured demo identity, authMode=demo-default). Non-demo deployments must
  enable require-auth. OIDC/login page/token UI are still open.
- Contract: OpenAPI securitySchemes.bearerAuth + /v1/auth endpoints; 105
  operations / 105 schemas; generated types and accepted lock updated.
- Not verified: production OIDC token validation, CSRF, front-end token
  forwarding, user admin UI, session cleanup job.
- Verified gateway error response for 401/403 has no user-supplied headers or
  tenant input accepted.



## Console login page & identity forwarding — v0.15.0 (2026-12-22)

- `npm run typecheck` and `next build` pass; route table includes `/login`,
  `/login/session`, `/login/session/current` and the Next Proxy (Middleware).
- Console started with `LOOM_CONTROL_URL=http://127.0.0.1:18080`, control started
  with `LOOM_IDENTITY_REQUIRE_AUTH=true`, database seeded (48 backend tests pass,
  Flyway V1–V12).
- No cookie: GET /login 200 shows 6 demo identities; GET / 307 to /login;
  GET /api/projects 401 UNAUTHENTICATED (rewrite must use the require-auth
  control URL at build time).
- POST /login/session with business_owner id: 201, Set-Cookie HttpOnly
  `loom_session` (Secure=false on local HTTP), next path preserved.
  POST /login/session with invalid id: 400.
- With cookie: GET /login shows 已登录 and the business_owner id;
  GET /api/auth/me via proxy returns authMode session/userId 0004;
  GET /api/projects via proxy 200; GET / home 200; account logout
  (`DELETE /login/session/current`) returns 200, removes cookie and the old
  bearer subsequently returns 401 AUTH_TOKEN_INVALID.
- Role check through real cookie path: business_owner POST
  /api/projects/{id}/locks → 404 RESOURCE_NOT_FOUND (no artifact.edit);
  builder login → /api/auth/me returns builder, lock POST 201,
  GET /api/projects/{id}/instances → 404 RESOURCE_NOT_FOUND (no runtime.access).
  This proves the proxy injects the logged-in Bearer rather than the default
  demo identity.
- Cookie is Secure when request protocol is https or x-forwarded-proto=https;
  local HTTP intentionally allows it for verification. No bearer is exposed
  to browser JS (HttpOnly).
- Not verified in a real browser: visual polish of /login, keyboard/tab order,
  browser back after logout, SSO/OIDC (still not implemented), CSRF.
- Note: the existing next.config rewrites bake LOOM_CONTROL_URL at build time;
  setting it only on `next start` still left /api pointed at 8080 in this
  verification, so build after setting the desired control URL.



## Phase-one governance infrastructure — v0.16.0 (2026-12-22)

- Fresh MySQL 9.1: Flyway V1–V13; `clean build` → 50 tests; console typecheck/build unchanged.
- **OIDC**: generated a local RSA key (kid `loom-test-1`), served JWKS at
  http://127.0.0.1:18090/jwks.json and started a second control with
  `LOOM_OIDC_JWK_SET_URI`, issuer, audience and demo sessions disabled.
  Valid RS256 JWT → GET /v1/auth/me 200 authMode `oidc`, tenant/user from
  claims; GET /v1/projects 200. Bad signature, wrong audience, wrong issuer,
  expired exp and missing tenant claim each → 401 AUTH_TOKEN_INVALID; no token →
  401 UNAUTHENTICATED; POST /v1/auth/demo-sessions → 403 DEMO_SESSION_DISABLED.
- **TenantGuard**: unit tests cover missing tenant predicate rejection and the
  unbound/global worker exemption. Authenticated GET /v1/projects, project,
  artifacts, projections, rebuild, idempotent rebuild and logout all passed
  with the runtime jOOQ listener installed. Cross-tenant integration: inserted
  independent tenant B/project B plus an app_owner grant for the same user;
  tenant A OIDC token listed only A projects and tenant B only B; A token → B
  project and B token → A project both 403 POLICY_DENIED, own projects 200.
- **Idempotency**: POST /v1/projects with `Idempotency-Key: phase1-idem-001`
  created one project (201); replay returned same id/status with
  `Idempotency-Replayed: true` and did not add a row; same key/different body →
  409 IDEMPOTENCY_CONFLICT. `ops.idempotency_key` recorded response_status 201,
  content-type application/json, 7-day expiry. Rebuild endpoint idempotency also
  replayed 200. Multipart is deliberately excluded.
- **Outbox**: seed ChangeSet validate → apply wrote one outbox row; scheduled
  worker (500ms smoke interval) moved it NEW→PUBLISHED, attempt_count=1,
  published_at set, last_error null. Another direct rebuild produced
  `inspected=6, projected=6`.
- **LowcodeProjector**: after rebuild, all 20 lowcode tables had data:
  lc_projection 6, lc_form 1, form fields 2, validators 1, process 1,
  process nodes 5, flows 5, timers 1, rule set/input/output 1 each, rule rows 2,
  conditions 2, view 1, columns 2, permission policy 1, testcase 1, steps 2.
  GET /v1/projects/{id}/projections listed 6 ready rows.
- **Auth audit**: demo session issue wrote `auth.demo_session_issued` (4 rows
  across smoke sessions), logout wrote `auth.demo_session_revoked` (1 row).
- OpenAPI: added projection/read-back and rebuild endpoints; 107 operations /
  107 schemas; authMode includes oidc.
- Not verified / still open: OIDC ES/PS algorithms, CSRF, user management UI,
  outbox crash recovery/retry by forced handler failure, multipart idempotency,
  expiration cleanup worker, and production OIDC provider interoperability.



## Executable process runtime — v0.17.0 (2026-12-22)

- Fresh MySQL 9.1 with Flyway V1–V14; 50 backend tests. Seed now maps
  user ...0007 → role.purchase_specialist, ...0008 → role.department_manager,
  ...0009 → role.general_manager (with runtime_user platform grants).
- Created release v1 via admin then started an instance as ...0007 with
  `{amount:"50000.00",expenseType:"goods"}`. Result: status running,
  currentNodeId manager_approval, initiatorId ...0007,
  variables.requiresGm=true. ...0007's task list was empty; ...0008's list had
  exactly one open manager_approval task assigned to role.department_manager.
- Task detail returns release-pinned form fields (`amount`, `expenseType`),
  visible/required state, allowedActions [approve,reject,transfer].
  ...0007 approving was 403 TASK_NOT_ASSIGNED. ...0008 approve → 200,
  instance moved to gm_approval and ...0009 got one task for
  role.general_manager; ...0009 approve → instance completed, currentNodeId
  end, finishedAt set; timeline shows both approvals in order.
- Conditional branch: amount 10000 → requiresGm=false; after manager approve
  instance completed with no general-manager task. 
- Rejection: ...0008 reject → task rejected, instance cancelled, no open tasks
  for 0008/0009. Withdraw by initiator ...0007 → 204, instance cancelled, open
  task count 0; second cancel → 409 INSTANCE_NOT_RUNNING.
- Transfer: ...0008 transfer manager task to ...0009 (toUserId) → assigneeKind
  user, assigneeUserId ...0009, ...0008 open count 0 / ...0009 count 1.
  Transferred user approved successfully, then got the gm_approval task.
- Notifications: ...0008 unread notification list included task_assigned.
  A task timer due_at plus task due_at were moved to past via SQL; the 500ms
  timer worker fired once, inserted task_overdue notification and
  sla_breached timeline action; `POST .../notifications/{id}/read` returned
  readAt non-null. A timezone bug (LocalDateTime/UTC mismatch) was found and
  fixed so task.overdue becomes true and dueAt/finishedAt remain aligned with
  API timestamps.
- Runtime-role API `GET /v1/projects/{id}/runtime-roles` returned the 3 seeded
  mappings. 
- Console: /login as ...0008, `/projects/{id}/tasks` 200 includes task center,
  task title, unread notifications; `/tasks/{id}` 200 includes runtime form
  fields and approve button. Approve via `/api/tasks/{id}/actions` using the
  HttpOnly cookie proxy succeeded; page then shows read-only state.
  A bug where task center called project.read (403 for runtime_user) was fixed
  by removing the project metadata dependency.
- OpenAPI: 119 operations / 115 schemas; added task/action/timeline/notification
  and runtime-role endpoints; ProcessInstanceView gained initiatorId/finishedAt.
- Not verified / still open: Flowable/BPMN and parallel/multi-sign, service
  tasks, compensation, concurrency races on task actions, retry/dead-letter for
  timers, notification delivery outside DB, field-level PermissionPolicy on
  task writes, actor-to-role admin UI.



## Verification, generation & agent closure — v0.18.0 (2026-12-22)

- Fresh MySQL 9.1 with Flyway V1–V15; 50 backend tests. With a confirmed
  AppSpec P0 acceptance `REQ-001`, ChangeSet validate → `warned` with
  `TEST_P0_COVERAGE_MISSING`. POST `/v1/change-sets/{id}/auto-fix` returned
  beforeStatus warned, afterStatus passed, appliedFixes
  `generate_test_cases:3` (normal/boundary/exception), remainingBlockers [].
  New testcase artifacts: test.auto.expense.purchase.v1.{normal,boundary,exception};
  all simulated passed. A second generator call for the same AppSpec returned
  generated=0, reused=3 (idempotent by appSpec version).
- G5: after simulating the old seed test too, preflight passed all 8 checks
  including new `G5_P0_COVERAGE` ("all 1 P0 acceptance refs are covered").
  AppSpec v2 with an extra P0 requirement later caused AgentRun to generate
  v2-named testcases and return validation passed.
- AgentRun: created a scoped run (scope capabilities `test.run`, changeSetId,
  maxToolCalls=10) → execute → state `review_ready`, result validationStatus
  passed, generatedTestCases=3, checkpoints 3 (planning/generated/review_ready),
  tool calls 3 (change_set.validate:none/ok, testcase.generate:candidate/ok,
  change_set.validate:none/ok) with request/response digests.
  Budget smoke with maxToolCalls=1 on another uncovered ChangeSet failed with
  errorCode `AGENT_BUDGET_EXCEEDED`, 1 tool call and 1 checkpoint. Agent run
  states persisted in agent.agent_run; V15 adds scope_id/input_json/result_json.
- Model gateway: PUT tenant policy with a bad provider then a local fake
  OpenAI-compatible provider (actual HTTP at 127.0.0.1:18091), route
  phase3.smoke. POST /v1/model-gateway/invoke with input containing an email and
  phone → providerId fake-openai, provider saw `[REDACTED]_EMAIL` and
  `[REDACTED]_PHONE`, redacted=true, fallbackUsed=true, failedProviders
  [bad-provider], content MOCK_REPLY, usage 21/5, duration 47ms. Audit event
  model_gateway.invoked stored digests only. Credentials are read from env,
  never stored in policy.
- OpenAPI now 127 operations / 125 schemas (added testcase generation,
  auto-fix, agent-run lifecycle, model invoke). Test count remains 50.
- Not verified / still open: real external provider contract beyond
  OpenAI-compatible chat completions (no streaming, native vendor APIs),
  provider retry accounting/cost ledger, LLM-generated TestCases or arbitrary
  code repair, full G5 semantic proof, Agent-generated ChangeSet mutations,
  concurrent AgentRun execution. Auto-fix only addresses missing P0 TestCase
  coverage; it does not rewrite operations or fix all validation findings.



## Release governance — v0.19.0 (2026-12-23)

- Fresh MySQL 9.1 with Flyway V1–V16; 50 backend tests. Setup: confirmed
  AppSpec → auto-fix generated 3 TestCases → simulate old seed test too →
  apply seed ChangeSet → release v1 preflight passed all 8 checks including
  G5_P0_COVERAGE. notes v1 (previousVersionNo null): 9 changed / 9 artifacts,
  testEvidence "TestCases: 4 (latest simulation passed: 4)", preflight
  passed. impact v1: 9 total / 9 changed, 0 running instances, 0 open tasks.
- H3: dev and staging promotion passed for v1. prod promote with approvedBy
  only (no approvalId) → 409 H3_APPROVAL_REQUIRED. Request H3 as admin → 201
  pending with summary keys notes/impact and notes.summary "v1: 9 changed /
  9 artifacts; preflight passed". Admin decide (no release.approve) → 403
  RELEASE_APPROVE_REQUIRED (NO_GRANT). release_approver ...0005 approve → 200
  approved; release status approved. prod promote traffic=100 + approvalId →
  200 active; approval consumedAt set.
- H3 v2: preflight passed; dev/staging. Request #1, ...0005 reject → status
  rejected. Request #2 new id, ...0005 approve → approved. prod canary
  traffic=10 + approvalId → 200 canary; project.activeReleaseId=v2.
- Routing: 80 keys → 7 release v2 canary, 73 release v1 baseline; sample
  bucket 3 selected v2 (CANARY_BUCKET_SELECTED), bucket 11 selected v1
  (BASELINE_FALLBACK), repeated key same result. POST instances with
  routingKey bucket 3 and no releaseId → instance releaseId=v2, releaseVersion
  2, currentNodeId manager_approval. impact after: runningInstancesOnRelease
  1, openTasksOnRelease 1, scheduledTimersOnRelease 1.
- Health auto-pause: POST /health {errorRate:.01,threshold:.05,
  blockingEvents:2,blockingThreshold:1} → paused. Route for former canary
  key → release v1 fallbackUsed true CANARY_PAUSED_BASELINE. rollback-impact
  shows targetReleaseId=v1, current instances 1, target 0, open tasks 1,
  scheduled timers 1, instancesRemainPinned true, warnings about explicit
  migration. POST /rollback (approvedBy ...0005) from paused → v1 active
  (versionNo 1); route for same key then returns v1 active 100
  ACTIVE_ALL_TRAFFIC.
- Console: `/projects/{id}/releases` 200 includes 发布与审批 and v2;
  `/releases/{v2}` 200 includes 自动发布说明, 发布影响, H3, 运行发布前检查 and
  申请 H3 发布审批. H3 approval/preflight actions were exercised through the
  authenticated HTTP API directly; page rendering verified with cookie.
- OpenAPI 135 operations / 134 schemas; README and contract-lock accepted.
- Deliberate limits: H3 is single-approver; no multi-sign, withdrawal or
  expiry; rollback still uses approvedBy without a new H3 record; routing is
  a control-plane deterministic decision used by instance creation, not an
  actual load balancer; blockingEvents and errorRate are caller-reported; no
  integration-binding impact; notes previous-version selection is by release
  version not deployment history.
- Not verified: multi-approver/withdraw/expiry, concurrent approvals,
  actual gateway/load balancer percent routing, automated monitoring feed.



## Data protection & observability — v0.20.0 (2026-12-23)

- Fresh MySQL 9.1 with Flyway V1–V17; 50 backend tests. V17 created
  ops.audit_seal, data_subject_request, data_consent and the audit_event
  append-only UPDATE/DELETE triggers.
- Audit: auditor ...0006 login → `/v1/audit-events/export` 200 JSON with
  sealId / eventCount=1 / rootHash. POST seal verify 200 valid=true with
  storedRootHash == recomputedRootHash and count 1. GET seals 200 list,
  export?format=csv 200 text/csv with X-Audit-Seal header and CSV header row.
  Direct SQL UPDATE ops.audit_event from the mysql client failed with ERROR
  1644 (45000): audit_event is append-only.
- Data protection: classification returned 2 form fields (amount, expenseType)
  as internal (counts public 0/internal 2/sensitive 0/restricted 0).
  mask-preview with email+phone+amount+note returned
  email `[REDACTED]_EMAIL`, phone `[REDACTED]_PHONE`, amount/note unchanged,
  flags email/phone masked=true, originalDigest returned (no raw original).
- Data subject requests for ...0007: export completed with
  sessions=1, roles=1, applicationRoles=1, auditEvents=1, notifications=0.
  withdraw_consent completed (`consentWithdrawn:true`, purposes
  model_training,analytics). delete completed: identitySessionsDeleted 1,
  consentsDeleted 2, applicationRolesRevoked 1, projectRolesRevoked 1,
  auditRetainedForLegalCompliance true. The old bearer then returned 401
  AUTH_TOKEN_INVALID and a new demo-session request returned 404 USER_NOT_FOUND.
- Retention purge (tenant admin) returned retentionDays=30 and
  identitySessionsDeleted=1 after expiring one session; idempotency 0,
  notifications 0, outbox 0, auditEventsRetained true.
- Observability: after 19 requests, overview returned total 19, serverErrors 0,
  errorRate 0, avgLatencyMs 26.466, maxLatencyMs 239.59, top route
  POST /v1/auth/demo-sessions (6), business auditEvents/auditSeals populated,
  alerts [] and /alerts 200. After cookie login and more calls, overview still
  200. `/api/observability/overview` through Next cookie proxy returned 200.
- Console `/observability` 200 shows 运行概览与告警/请求指标/业务指标/活跃告警.
- OpenAPI 147 operations / 146 schemas; README section and contract-lock accepted.
- Limits: field masking is classification+preview only (not globally enforced
  on all read APIs); retention has an operator endpoint only (no persistent
  scheduler runner); alerts are computed in-process and not sent to external
  monitoring/on-call; request metrics reset on restart; audit export is finite
  (no pagination) and append-only trigger protects normal SQL but a DBA with
  DDL privileges can still drop it (seal verification exposes altered history).
- Not verified: high-load/load-shedding behavior, legal-hold expiry workflows,
  automated external alert delivery, true PII erasure from immutable audit.



## Scale governance — v0.21.0 (2026-12-23)

- Fresh MySQL 9.1 with Flyway V1–V18; 50 backend tests. V18 created
  project_memory, ai_budget_policy and ai_spend_ledger.
- Memory lifecycle ...0002: create → 201 proposed sourceRef `REQ-001#AC-1`;
  proposed list=1; context before confirm=0; confirm → confirmed; context
  after confirm=1; PUT edit → proposed; reconfirm → confirmed; expire →
  expired; context emptied; DELETE → 204; GET → 404 PROJECT_MEMORY_NOT_FOUND.
  A term created with expiry now+1s was confirmed then GET after 1.3s returned
  status=expired; context excluded it. (A first attempt exposed a timezone
  conversion bug: stored expiry was 8h offset; memory storage now converts
  Instant via system zone and reads the inverse; after fix expiry semantics
  verified.) A confirmed constraint remains for runtime answer smoke.
- Runtime assistance: POST /assistant/suggestions kind=answer → 201; answer
  included policy answer plus confirmed memory decision and constraint;
  citations included two `kind=project_memory` entries. (Memory is therefore
  consumed by the runtime answer path; main generator/model prompt still not
  auto-injected.)
- AI budget: initial unconfigured policy disabled. PUT set enabled,
  monthlyBudgetMicros=1000, warning=80, maxConcurrentAgentRuns=1,
  prices 1,000,000/2,000,000, reason. Local OpenAI-compatible stub returns
  usage prompt=500 completion=300. invoke with projectId → 200, provider
  local-safe, content `phase6-stub-ok`; ledger cost=1100 micros; budget
  summary status exceeded (used 1100, remaining -100, usedPercent 110);
  `/observability/overview` aiSpendMicrosThisMonth=1100 and alerts
  included AI_BUDGET_EXCEEDED. Second invoke → 409 AI_BUDGET_EXCEEDED.
  PUT top-up 5000 → invoke 200 (used 2200), adjustment -200 → used=2000.
  Then set 1500 and adjustment -800 → used 1200 = 80% status warning,
  alerts BUDGET_WARNING. `ai_budget.updated` audit rows=3 and
  `ai_budget.adjusted`=2 at that point. ai-spend endpoint returned
  [manual_adjustment -200, model_invocation 1100, model_invocation 1100].
- AgentRun concurrency: scope created 201 (test.run capability); first
  verification run created 201 queued; second create returned 409
  AGENT_CONCURRENCY_LIMIT (activeAgentRuns reached max 1); first run
  cancelled. This gate is count-then-insert, not a DB lock.
- Console: `/projects/{id}/memories` 200 contains 项目记忆/confirmed content/
  确认/遗忘; `/projects/{id}/ai-cost` 200 contains AI 预算与成本/预算使用/消费台账/
  变更原因; `/api/projects/{id}/ai-budget` used=1200; memory context via proxy
  returned 2; project page includes 项目记忆 and AI 成本 links.
- OpenAPI 159 operations / 154 schemas; contract-lock accepted; console
  typecheck/build passed; `make verify` passed.
- Limits: memory retrieval is LIKE-based, not embeddings; only runtime answer
  auto-cites confirmed memory; expiry sweep is lazy on list/get/context (no
  background job); budget concurrency gate is non-atomic; cost is linear
  token-usage only (no fixed/retry/cache/currency); project attribution
  requires projectId; manual adjustment changes usage ledger not budget;
  budget top-up is PUT audited (no multi-step top-up approval).
- Not verified: concurrent AgentRun creation race under simultaneous requests,
  large memory sets, real provider pricing accuracy, cross-tenant negative
  API probe beyond the tenant-scoped queries.



## v0.21.1 bugfix — project detail access after creation (2026-12-23)

- Root cause verified on the user demo DB: newest projects created by ...0002 had
  zero `project_role_assignment` rows and `/v1/access/me?projectId=...` returned
  roles `[platform_admin]` without `project.read`; detail GET returned 403
  POLICY_DENIED, so the Next detail route became notFound.
- Fix: ProjectService.create now inserts explicit project-level `app_owner` for
  the creator in the same transaction and writes `access.role.granted`.
- V19 migration backfills project creator `app_owner` when no app_owner row ever
  exists for that project/creator (revoked rows are not resurrected).
- Fresh MySQL smoke: start Flyway at target 18, insert legacy orphan project,
  access.me lacks project.read, detail GET 403; restart at latest → V19 applied
  → access.me roles [platform_admin, app_owner], detail GET 200. Then
  POST /v1/projects (creator ...0002) → 201, immediate detail GET 200,
  access.me includes app_owner/project.read, requirements GET 200.
- Regression test ProjectServiceTest (Mockito): creator app_owner upsert + audit
  verified. Backend tests: 51.
- Console: new project now router.push('/projects/{id}') after successful 201;
  typecheck/build passed.
- Verification: Flyway V1–V19 (19 migrations) after
  patch; contract generated and make verify passed after version 0.21.1 bump.
- Operational note: rebuilt/restarted the local Compose demo containers so the
  existing MySQL data got V19 and previously unreachable projects become
  owner-accessible; no data was deleted.



## v0.21.2 bugfix — requirement submit "Resource not found" (2026-12-23)

- Live `ops.audit_event` showed the actor behind the reported failure was
  ...0006 (auditor) on POST /v1/projects/{projectId}/requirements with
  required [spec.edit], reason POLICY_DENIED. Auditor can read the project
  (project.read) but has no spec.edit; AccessInterceptor masked it as 404
  RESOURCE_NOT_FOUND. This was not a missing route or missing project.
- Fix: hidden-resource denials for callers that already hold project.read now
  return 403 POLICY_DENIED with detail "Permission denied: required spec.edit"
  and details.requiredActions ["spec.edit"]. Callers without project.read still
  get 404 RESOURCE_NOT_FOUND (anti-enumeration behavior retained).
- Console project page now reads /v1/access/me?projectId= and:
  - renders NewRequirementForm only when spec.edit;
  - otherwise shows a read-only panel naming current roles and spec.edit;
  - renders NewChangeSetForm only when change.request, otherwise read-only note;
  - hides studio/access/tasks/release/memory/AI-cost links whose action is missing.
- NewRequirementForm translates 403/404 into a clear permission prompt ("需要
  spec.edit ... 登录 / 身份切换到应用所有者或构建者").
- Fresh V19 MySQL smoke: admin (owner) creates project then POST requirement →
  201 clarifying; requirement GET/analysis/clarifications/attachments/app-specs
  all 200. Auditor GET requirements → 200; auditor POST → 403
  POLICY_DENIED, detail "Permission denied: required spec.edit",
  details.requiredActions ["spec.edit"]. Admin POST → 201.
- Console smoke via cookie: auditor /projects/{id} 200 contains "当前身份不能
  提交需求" and spec.edit but does not contain NEW REQUIREMENT; owner page
  still contains NEW REQUIREMENT and NEW CHANGE SET.
- Tests: AccessInterceptorPermissionTest (2) added: readable project without
  write action → 403 POLICY_DENIED; caller without project.read → 404.
  Backend tests: 53. Console typecheck/build passed; make verify passed at
  v0.21.2.



## v0.21.3 bugfix — AppSpec H1 confirm permission (2026-12-23)

- Audit evidence: actor ...0002 (platform_admin + app_owner) attempted
  POST /v1/app-specs/{appSpecId}/confirm four times and failed 403 with
  required [spec.confirm]; auditor ...0006 also attempted. This is expected
  SoD/role behavior: H1 is reserved to business_owner. app_owner may edit but
  not confirm; auditor is read-only.
- Requirement page now reads /v1/access/me?projectId= and passes canEdit/
  canConfirm to AppSpecEditor. Without spec.confirm, the confirm button is
  not rendered and an explanatory H1 notice names the current roles, the
  business_owner role and the access page/login switch path. Without spec.edit,
  generate/save, clarification responses, attachment upload and generation
  launcher become read-only.
- AppSpecEditor 403 message is now an H1 guidance message ("需要业务负责人
  spec.confirm"); business_owner can still confirm a draft while canEdit=false.
- Smoke after deployment: project owner ...0002 on a requirement with draft
  AppSpec no longer sees "确认 AppSpec（H1）"; page contains H1 hint and
  business_owner instructions. Auditor sees read-only page. Fresh DB flow:
  ...0002 confirm → 403 spec.confirm; assign ...0004 business_owner via
  platform-admin role.assign → ...0004 access includes spec.confirm but no
  spec.edit; ...0002 resolved the 3 clarifications and regenerated the draft;
  ...0004 confirm → 200 confirmed (confirmedBy ...0004). Build/typecheck pass.
- No route/schema/data change. 53 backend tests remain green.
- To complete H1 in the demo: go to /projects/{id}/access → assign
  business_owner to ...0004 (or ...0002 for single-user demo) → login as that
  identity → confirm AppSpec.



## v0.21.4 bugfix — builder project visibility and generation (2026-12-23)

- Audit evidence: ...0003 (builder) repeatedly got 403 for project, requirements,
  artifacts, change-sets on the newest project because it had only ...0002:app_owner
  (builder role is project-scoped, no builder assignment on that project).
  Home list previously returned all tenant projects to any role, so builder saw
  a project it could not open.
- Fix: ProjectService.list filters with access.effectiveFor(...).roles(); builder
  now only sees assigned projects, tenant-level roles (auditor/platform_admin)
  still see all. Home copy says so. New project still grants creator app_owner.
- Root of "cannot build": generation requires a confirmed AppSpec (H1 is
  business_owner with spec.confirm; builder does not have it). Order is
  business_owner confirms → builder creates plan → run.
- Live project completed: ...0003 builder and ...0004 business_owner were
  assigned on 01A2A0C43E8E7FA0A85B2A770814A524; latest v7 AppSpec confirmed
  (openIssues 0, clarifications resolved); builder then created plan
  01a2a18f-158b-7f3f-bcb1-e106089c244b and POST run → completed with all 6
  tasks complete and 6 artifacts. Live builder list before grant showed only
  old assigned projects; after grant it included this project and detail GET
  returned 200.
- Fresh DB end-to-end: builder project list after grant includes new project;
  detail 200; POST /v1/app-specs/{confirmedId}/generation-plans → 201 queued,
  6 tasks pending; POST /generation-plans/{id}/run → 200 completed
  (permission/rule/form/process/view_my/view_todo all complete).
  Before assignment: list hides project, detail 403.
- Backend tests: 54 (ProjectService list filter test added). Console build
  passed; make verify passed at 0.21.4; OpenAPI version bumped only.



## v0.21.5 bugfix — builder cannot read 网络登记 project data (2026-12-23)

- Audit: ...0003 builder attempted GET /v1/requirements/{requirementId} on project
  01A2A1F4-1B6D-7DCC-AE3F-38CFBD711A89 and got 403 required [project.read].
  `/v1/access/me?projectId=` for ...0003 returned roles=[]: network-registration only had
  ...0002:app_owner, no builder assignment. Not a data loss and not a data query bug.
- Project inventory: 1 requirement ("表单生成编码和名字字段"), 1 draft AppSpec v1,
  0 artifact, 0 change set, 0 process instance, 0 release, 0 generation plan.
- Live data fix: assigned ...0003 `builder` on 网络登记. Verified builder GET product
  200 (network registration), requirements 200 (1 item), requirement detail 200,
  analysis 200, AppSpec 200.
- UI fix: HomePage now fetches /v1/access/me (tenant action context) and only renders
  NewProjectForm if project.create or role.assign is present. Builder/business_owner
  without tenant create grant get a read-only notice; prevents the observed
  403 attempts from 0003/0004 at POST /v1/projects. Project list filter from v0.21.4
  remains (builder sees only assigned projects).
- H1 prerequisite: 网络登记 AppSpec is still draft; business_owner must confirm (H1)
  before a generation plan can be created. Builder has project.read/spec.edit and
  can read the requirement/draft; cannot spec.confirm by design.
- Backend tests remain 54; console typecheck/build passed; make verify passed at 0.21.5.


## Not verified here

- MySQL 8.4 exact runtime (the smoke used 9.1 from a cached local image; the
  repository's compose target is 8.4).
- OIDC / OPA / CSRF, idempotency replay, full G0–G4 validation, Flowable and
  release endpoints are design backlog, not implemented in this slice.

## Known deviations / deliberate shortcuts

- `CanonicalJson` is a sorted-key canonicalizer, not a full RFC 8785 JCS
  implementation.
- `ChangeSet.validate` is structural preview only; it writes `warned` and
  marks G2–G4 `skipped`.
- ChangeSet creation accepts manual patch operations; agent generation and
  async Tool API flow are not implemented.
- UI reads via server components when `LOOM_CONTROL_URL` is set; browser writes
  use same-origin `/api/*` rewrite to `/v1/*`.
