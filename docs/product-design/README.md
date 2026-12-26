# 灵构 AI 低代码平台 · MVP 产品设计文档包 v0.21.0

生成日期：2026-12-23  
事实基线：`v0.21.0` 已实现代码、Flyway V1–V18、OpenAPI 159 operations / 154 schemas、`docs/verification.md`

## 文档清单

| 文件 | 说明 |
|---|---|
| `MVP产品设计文档_v0.21.0.docx` | 主文档，28 页：定位、用户角色、MVP 范围、架构与对象、闭环门禁、详细功能设计、接口权限、非功能与验收、路线、67 条功能附录、术语与指标 |
| `MVP产品设计文档_v0.21.0.pdf` | 主文档的渲染版，带书签与正确目录页码 |
| `MVP产品功能与权限矩阵_v0.21.0.xlsx` | 配套工作簿：能力域、67 条功能、角色权限矩阵、状态机、阶段路线、指标字典、验收记录、边界风险 |
| `mvp_data.py` | 文档与矩阵共用的事实数据（能力域、功能、阶段、角色、术语、指标） |
| `build_mvp_design_doc.py` | 主文档 DOCX 生成脚本；支持 `--pages toc_pages.json` 回填目录页码 |
| `build_mvp_matrix.py` | 配套 XLSX 生成脚本 |
| `assets/mvp_cover.png` | 主文档封面 |
| `toc_titles.json` / `toc_pages.json` | 目录条目与渲染后的页码映射 |

## 阅读顺序

1. 主文档第 01–05 章：产品定位、用户与角色、MVP 范围、总体架构、核心闭环与门禁。
2. 主文档第 06 章：逐域功能设计（需求、生成、设计/变更、验证/评测、Agent/模型、运行时、辅助、发布、数据与可观测、记忆、AI 成本）。
3. 主文档第 07–08 章：接口/权限约束、非功能、验收结果与边界。
4. 主文档附录 A：67 条 MVP 功能逐条验收证据。
5. 配套 XLSX：按模块筛选功能，按矩阵核对角色权限，按验收记录复核 smoke 结果。

## 使用口径

- 文档中的“已实现”指当前 v0.21.0 代码存在，并且有接口 smoke、测试或渲染验证证据；不等同于生产终态。
- “边界”是明确未达到生产级的剩余工作，已在第 08 章、附录 B 与工作簿 `08_边界与风险` 列出。
- 代码与 `contracts/openapi/loom-control.v1.yaml` 是最终事实源；本文档用于产品评审、验收与迭代基线。

## 复现生成

需要 python-docx、Pillow、openpyxl、pypdf，以及 `../灵构AI低代码平台_设计文档包_V1.0/07_源文件/docx_book.py`（复用已有文档样式）。

```bash
python build_mvp_design_doc.py                  # 第一遍构建，目录页码先为占位
# 用 LibreOffice / document_convert 转 PDF 后，按 PDF 正文页码生成 toc_pages.json
python build_mvp_design_doc.py --pages toc_pages.json
python build_mvp_matrix.py
```

主文档 PDF 的目录页码已与正文页脚核对；正文没有空白页。
