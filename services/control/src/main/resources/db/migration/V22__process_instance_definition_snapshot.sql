-- 发起实例时锁定流程/表单/规则定义快照（JSON 序列化的 RuntimeDefinitionService.Snapshot）。
-- 这样未绑定发布版本的实例在运行途中也不会因为后续设计器 H2 修改而中途换参数；
-- 绑定发布版本的实例同样直接读取发起时写入的快照，实例详情与任务流转完全一致。

ALTER TABLE process_instance
  ADD COLUMN definition_snapshot_json JSON NULL AFTER variables_json;
