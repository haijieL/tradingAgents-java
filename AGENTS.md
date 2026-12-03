# AGENTS.md — trading-agents-java

A 股投研多智能体系统：后端 Spring Boot 4.2 + Spring AI 2.1 + Spring AI Alibaba agent-framework 2.1.0.1（ReactAgent 内核），前端 Vue 3 + Vite，**前后端分离**。JDK 21。

## 构建与运行

```bash
# JAVA_HOME 必须先指向 JDK 21（未配置时 mvnw 报 "JAVA_HOME not found"）
export JAVA_HOME=/c/Users/17478/.jdks/ms-21.0.13.0.2   # Git Bash；Windows 用户级变量已注册，新开终端自动生效

./mvnw.cmd -q compile          # 编译
./mvnw.cmd test                # 单测（26 个）
./mvnw.cmd spring-boot:run     # 启动（8080，约 8–12s）
```

- 前端：`frontend/` 下 `npm run dev`（vite，3000 端口，代理 `/api` → 8080）；`npm run build` 产物在 `frontend/dist/`，**严禁**同步到 `src/main/resources/static/`（前后端分离，该目录已 gitignore）。
- Git Bash 里 curl 发含中文的 JSON 必须走文件：`printf '{"content":"..."}' > /tmp/m.json && curl --data-binary @/tmp/m.json -H "Content-Type: application/json;charset=UTF-8"`。
- 日志：`logs/trading-agents.log`（`org.springframework.ai` 已开 DEBUG，工具调用看 `MethodToolCallback` 行）。

## 目录与架构边界

- `src/main/java/com/tradingagents/`
  - `api/`：Controller、AnalysisService（分析编排入口：数据准备→记忆召回→图执行→断点落库→记忆存储）、DTO、JPA 实体
  - `core/graph/`：编排层。`AgentGraph`/`GraphNode` 仅是阶段配置载体；`PipelineService` 从 `pipeline_node` 表动态建图（每次分析重读，支持热更新）；`SaaStageRunner` 负责**阶段内** SAA StateGraph 子段（线性链 / 辩论条件边轮转）；`GraphExecutor` 负责**阶段间**循环、断点回调、并行阶段的模型分组外层（同模型串行防 API 限流 / 异模型组间并行）
  - `core/node/`、`core/state/`、`core/event/`：AgentNode 接口、NodeResult、AgentState（共享可变状态）、GraphEvent（SSE 事件）
  - `chat/`：对话链路。`AdvisorAgent`（ReactAgent 内核 + 单例 MemorySaver，threadId=`chat-{sessionId}`）、`AdvisorService`（SSE start/message/done + chat_message 持久化）
  - `model/ModelClientResolver`：按 agent 最新配置动态构建 ChatModel（`resolveChatModel` 给 ReactAgent，`resolve` 给 ChatClient），共用缓存，`clearCache` 同步失效
  - `agent/tools/`：`@Tool` Bean（K线/新闻/记忆/持仓查询、财联社快讯），经 `ToolCallbacks.from(bean)` 转换
- `frontend/src/views/`：页面组件，通过 `/api` 访问后端，**不感知 SSE 契约以外的任何后端实现**
- `docs/`：本地改造文档（gitignored，不入库）

## 不可破坏的契约（改动前必查）

1. **SSE JSON 契约**：分析事件 `graphStart/phaseStart/nodeStart/nodeComplete/nodeError/graphComplete`（辩论节点名带「(第N轮)」）；对话 `start/message/done/error`。前端零改动是硬约束。
2. **断点续连**：`analysis_report.stage` + `state_snapshot` JSON，按 stage 粒度 resume（`AnalysisService.restoreState` / `getResumeStageIndex`）。
3. **模型热切换**：`agent_config` + `model_provider` 表 → 每次执行按最新配置重建 ReactAgent（轻对象）；模型名/温度配在 ChatModel 层。
4. **`buildUserPrompt` / `handleOutput`**（DynamicPipelineAgent）：按 contextType 注入上下文与路由输出到 AgentState 字段，是所有节点的输入输出契约。

## 已知坑

- **ReactAgent 吞模型异常**：`AgentLlmNode` 在非 propagate 模式把模型调用异常变成 `"Exception: ..."` 伪成功文本返回——新调用点必须像 `DynamicPipelineAgent` 一样检测该前缀并转 failure。
- **结构化输出**：`outputType` 走 TOOL 策略（内置 `__saa_structured_output` 工具），`callStructured` 失败抛 `StructuredOutputException`（RuntimeException）→ 用 `ReactAgentNodeFactory.createTextOnly` 纯文本降级。
- **PipelineNode 实体默认值陷阱**：`stageType` 默认 `"AUTO"`、`debateRounds` 默认 2，`PUT /api/pipeline/{id}` patch 不带这些字段会被默认值覆盖——改配置必须显式传全。
- **baseUrl 含 `/v1`**：Spring AI 2.1 底层为 OpenAI Java SDK，`model_provider.base_url` 必须是完整 API 根（如 `.../compatible-mode/v1`）。
- **辩手输出**：写 context key `debate_history` 供后续辩手注入对方论点；`analysis_report` 的 bull/bearArguments 列表正常流程恒空（既有行为，非回归）。
- **MemorySaver 进程内**：重启后对话运行时上下文丢失（DB 历史仍完整显示），属既定取舍。
- `logs/`、`frontend/node_modules`、`frontend/dist`、`docs/`、`src/main/resources/application.yml`（**含敏感信息，严禁提交**）均已 gitignore。

## 改动敏感区前必读

- `docs/项目架构解析.md` —— 深度参考：逐包类职责、全部 REST/SSE 端点与事件协议逐字段、contextType 路由表、数据库表、调用链时序、application.yml 配置项手册（含死配置清单）、易踩坑补充。
- `docs/reactAgent改造-分阶段任务清单.md` —— ReactAgent 改造全程实施记录，附录 D–G 含 Spring AI 2.1 / SAA 2.1.0.1 已核实 API 事实（OpenAiSetup 构建姿势、结构化输出 TOOL 策略、StateGraph/条件边签名、伪成功缺陷等）。改编排层、模型层、结构化输出前先查对应附录。
