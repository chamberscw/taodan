# loom-agent-worker

边界：AgentRun 状态机、任务 DAG、预算、检查点、Tool API 调用。

本 Phase 0 walking skeleton 不包含该服务实现。设计见 LMA-ARCH-003 第 5–6 章；与 control 的唯一写入通道是候选 ChangeSet / Tool API。它不直接写 `control.artifact_revision` 或 `release`。
