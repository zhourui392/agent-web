# 文档索引

根目录 [`README.md`](../README.md) 只提供项目概览和最短启动路径。本目录只保留当前使用、配置、开发、运维和仍有效的架构约束；已完成的迁移计划、实施记录和一次性验证报告由 Git 历史保存。

## 使用与运维

| 文档 | 内容 |
| --- | --- |
| [功能说明](features.md) | 对话、Knowledge Refinery 和平台运维的完整能力清单 |
| [安装与启动](getting-started.md) | 环境要求、服务脚本、前台启动、首次登录和本机 HTTP 开发 |
| [配置指南](configuration.md) | 工作空间、服务配置、NATIVE、敏感配置和常用环境变量 |
| [使用指南](user-guide.md) | 对话操作流程 |
| [API 指南](api.md) | 认证边界、ChatRun SSE 和能力来源接口 |
| [安全指南](security.md) | 已实现的安全控制与生产环境建议 |
| [公网 HTTPS 部署](public-deployment.md) | Caddy 拓扑、首次换密、启动与上线检查 |

## 开发与架构

| 文档 | 内容 |
| --- | --- |
| [开发指南](development.md) | 项目结构、测试金字塔、命令和发布前门禁 |
| [领域模型](domain-model.md) | 核心领域对象与关系 |
| [事件风暴](event-storming.md) | 业务命令、事件和策略 |
| [Agent Runtime 统一设计](agent-runtime-unification-design.md) | 统一 Runtime 的 Profile、执行绑定和迁移背景 |
