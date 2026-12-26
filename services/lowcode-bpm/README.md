# lowcode-bpm

边界：嵌入式 Flowable 7.x 执行内核、BPMN 子集编译、任务与 SLA、独立 schema。

本 Phase 0 walking skeleton 未实现 `lowcode-bpm` 服务，也没有创建 Flowable 的 `ACT_*` 表。设计约束见 LMA-TECH-005 第 5 章与 LMA-LC-010 的 ProcessDef；任何版本 / 回滚 / 在途实例逻辑不得在这里直接修改 `ACT_*`。
