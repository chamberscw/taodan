# 参考应用的 dev → staging → prod → rollback

两个参考应用均只使用 IR 文件；`import-app.mjs` 通过 `POST /v1/projects/{id}/reference-apps/import` 以 `origin=manual` 导入 6 份工件（AppSpec 文件是规格来源，不建 artifact）。不调用模型。

```bash
# 新建项目（或使用已有项目）
curl -s -X POST http://localhost:8080/v1/projects -H 'Content-Type: application/json' \
  -d '{"name":"手工参考应用 · 请假","description":"leave-request"}'

node examples/reference-apps/import-app.mjs leave-request <projectId>

# 创建不可变发布包（快照当前工件 revision/digest）
curl -s -X POST http://localhost:8080/v1/projects/<projectId>/releases \
  -H 'Content-Type: application/json' -d '{"note":"baseline"}' > release.json
RELEASE=$(node -p 'JSON.parse(require("fs").readFileSync("release.json","utf8")).id')

# 同一个 bundle digest 依次晋升；prod 需要独立审批人（demo seed: ...0005）
for ENV in dev staging; do
  curl -s -X POST http://localhost:8080/v1/releases/$RELEASE/promote \
    -H 'Content-Type: application/json' -d "{\"environment\":\"$ENV\"}"
done
curl -s -X POST http://localhost:8080/v1/releases/$RELEASE/promote \
  -H 'Content-Type: application/json' \
  -d '{"environment":"prod","approvedBy":"019b0000-0000-7000-8000-000000000005","note":"approved by release_approver"}'

# 再创建一个 bundle B，同样晋升到 prod
curl -s -X POST http://localhost:8080/v1/projects/<projectId>/releases \
  -H 'Content-Type: application/json' -d '{"note":"second bundle"}' > release-b.json
RELEASE_B=$(node -p 'JSON.parse(require("fs").readFileSync("release-b.json","utf8")).id')
for ENV in dev staging; do
  curl -s -X POST http://localhost:8080/v1/releases/$RELEASE_B/promote \
    -H 'Content-Type: application/json' -d "{\"environment\":\"$ENV\"}"
done
curl -s -X POST http://localhost:8080/v1/releases/$RELEASE_B/promote \
  -H 'Content-Type: application/json' \
  -d '{"environment":"prod","approvedBy":"019b0000-0000-7000-8000-000000000005"}'

# 当前 active 的 B 回滚到上一生产版本 A（{releaseId} 是当前 active 的 release）
curl -s -X POST http://localhost:8080/v1/releases/$RELEASE_B/rollback \
  -H 'Content-Type: application/json' \
  -d '{"approvedBy":"019b0000-0000-7000-8000-000000000005"}'
```

- dev：无前置条件；staging：该 bundle 必须已有 active dev deployment；prod：必须已有 active staging deployment + 一个与申请人不同且拥有 `release.approve` 的用户（`approvedBy`）。
- 同一 bundle digest 在所有环境不变，不重新编译；实际部署表记录环境、状态与 100% 流量。
- rollback 只允许当前 active 的生产 release；把当前部署置 `rolled_back`，恢复上一个已撤销的生产部署并更新 `project.active_release_id`。无上一版本时返回 `NO_ROLLBACK_TARGET`。
- 每次 create/promote/rollback 写 `ops.audit_event`，带 `traceId`。
- 对演示项目（`019b1000-0000-7000-8000-000000000001`）已预置 `expense-reimbursement` 等价的 seed 工件和 `release_approver` 用户 ...0005，可直接创建 release 验证。新项目需先通过 `/v1/access/assignments` 给审批人授予 `release_approver` 角色。
