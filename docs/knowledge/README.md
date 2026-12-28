# 项目 Wiki 来源

[manifest.json](manifest.json) 是 Lylflow 的版本化知识来源清单，按聊天、面试、问题审核、证据、工具、记忆、身份和构建存储组织八个模块。来源和测试都必须是同一固定 Git 提交中的普通文件。清单不包含应用 properties、部署配置、数据和构建输出。

接入时配置 `repositories[].knowledgeManifest=docs/knowledge/manifest.json`，并保留显式 `documents` 种子文档。只有包含此清单的提交可用于该模式；清单尚未进入远端 main 时，不得在远端初始化配置中提前启用。

修改模块入口、删除文件或移动测试时同步更新清单。Wiki 自动生成的概览、模块说明与证据页位于宿主 Wiki 目录，避免将运行数据放入本项目。

模型仅先读取概览，再按需获取模块和证据；工具结果保留快照、来源提交和行号。生成内容不代替当前代码和真实检查结果。评测使用独立标注的可观察执行记录，算法不自行证明技术事实。

设计和实施入口见[总览](../superpowers/plans/2026-12-04-agent-scope-wiki-issues.md)。
评测与验收：[评测说明](evaluation/README.md) 与 [Wiki 与 Issue 验收记录](../operations/wiki-issue-acceptance.md)。
