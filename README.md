# TradingAgents Java

## 功能展示

<table>
<tr>
<td width="50%"><img src="screenshots/analysis-done.png" alt="智能分析：研报产出与决策概览"/></td>
<td width="50%"><img src="screenshots/market.png" alt="行情数据：K线与市场情绪"/></td>
</tr>
<tr>
<td width="50%"><img src="screenshots/pipeline.png" alt="流水线编排"/></td>
<td width="50%"><img src="screenshots/chat.png" alt="投研顾问对话"/></td>
</tr>
<tr>
</tr>
</table>

> Java 生态多智能体投研框架 —— 动态流水线编排 · 多专家协同分析 · 持续进化的决策记忆

一个基于 Spring AI 2.1 与 Spring AI Alibaba agent-framework 的多智能体金融分析系统。整条分析链编排为单个 StateGraph，多个 AI 专家分工协作产出研报与交易建议；系统每日自动复盘持仓、反思决策对错，把经验教训沉淀到向量记忆，让下一次分析更聪明。

## 核心特性

- **单图编排（SAA StateGraph）**：整条分析链是一个 StateGraph——条件边入口路由、并行阶段全节点 fork/join 并发、辩论阶段条件边轮转，一次执行驱动到底。
- **动态分析流水线**：流水线节点存于数据库，可在「流水线」页面可视化增删、排序，配置每个节点的提示词模板与上下文路由，运行期热更新（`PUT /api/pipeline/{id}`）；需要串行的专家拆成多个阶段即可。
- **专家协同分析**：技术面 / 消息面 / 情绪面 / 基本面四分析师并行独立研判，各自绑定 tool-calling 工具自主查数（行情、基本面、新闻、情绪、大盘、资金、筹码），投资决策综合裁决，交易计划、风控审查逐级落地；辩论模式（多头 ⇄ 空头多轮对抗）可按需配置。
- **断点续连（双轨）**：SAA 原生 checkpoint 按阶段边界落库 + 报告状态快照双轨；服务重启后可从断点阶段恢复，拓扑变更时凭指纹校验拒绝续跑、零 token 浪费。
- **模型热切换**：模型源与各 Agent 模型配置存库，每次执行按最新配置动态重建模型客户端，改配置无需重启。
- **真实 token 计量**：每次真实 LLM 调用记录 prompt/completion token 用量与耗时，分析报告汇总各节点的模型与消耗。
- **统一工具体系**：23 个 tool-calling 工具（行情/基本面/新闻/情绪/大盘指数/资金面/筹码七族 + 对话顾问 5 个）启动自动注册进 ToolRegistry，`GET /api/tools` 可查、按分类过滤；分析节点经 `pipeline_node.tool_keys` 配置绑定工具子集（存库热生效，改配置下次执行即用、无需重启）；工具带交易日回退、统一错误文案与手写指标库等公共支撑，新增工具只需一个 Bean + 注解。
- **投研顾问对话**：独立的对话式 AI 顾问，token 级流式输出，多轮对话与 tool-calling，可实时查询 K 线、技术指标、财联社快讯、历史记忆与当前持仓；会话上下文持久化，重启可接续。
- **持续进化的记忆（RAG）**：两层向量记忆——情境记忆（每次分析的市场快照）与教训记忆（事后反思）。召回时用当前市场情境动态生成 query，并支持跨股票迁移通用教训。
- **每日自动复盘**：每个交易日收盘后自动评估持仓，用 LLM 判断决策对错、结论是否被推翻，自动生成反思并存入向量库。
- **模拟交易闭环**：分析 → 决策 → 一键执行模拟交易 → 持仓复盘 → 反哺下次分析。
- **实时流式**：SSE 推送阶段/节点执行进度与辩论轮次。

## 技术栈

| 层级 | 技术 |
|------|------|
| 后端框架 | Spring Boot 4.2 + Java 21（Virtual Threads） |
| AI 编排 | Spring AI 2.1 + Spring AI Alibaba agent-framework 2.1.0.1（ReactAgent 内核） |
| 模型接入 | OpenAI 兼容 API（DashScope / DeepSeek / SiliconFlow 等），模型源存库可热切换 |
| 数据库 | TimescaleDB（PG16）+ PgVector 向量库 |
| 前端 | Vue 3 + Element Plus + ECharts + Vite |
| 数据源 | 东方财富 / 腾讯行情 / 财联社快讯 / 沪深北交易所官网（公开接口） |

## 分析流水线

默认流水线（可在「流水线」页面自定义）：

```
[阶段1 · 研究 — 并发]
  技术面 ─┐
  消息面 ─┼── StateGraph fork/join 四分析师同时执行
  情绪面 ─┤
  基本面 ─┘
       │
[阶段2 · 投资决策]
  投资总监（综合四份研报给出方向判断）
       │
[阶段3 · 交易计划]
  交易员（把决策转化为可执行计划）
       │
[阶段4 · 风控与最终决策]
  风控委员会主席（三视角审查 + 最终裁定）
```

每个节点的提示词模板、输出路由、启停均可在「流水线」页面配置；分析师绑定的工具存于数据库（`pipeline_node.tool_keys`），改绑定下次执行即生效。辩论模式（多头 ⇄ 空头多轮对抗）与投资委员会（CIO）节点可按需插入。四个分析师互不依赖，一次分析约 3 分钟。

## 快速开始

### 1. 启动数据库

```bash
docker compose up -d
```

### 2. 初始化数据库表

导入 `src/main/resources/db/01-init.sql`（数据库终态基线，单文件一次执行到位，幂等可重复；docker 首次启动经 docker-entrypoint-initdb.d 自动执行）。

### 3. 配置基础连接

编辑 `src/main/resources/application.yml`（含密钥，已在 .gitignore 中，不会误提交）：

- 数据源连接、PgVector 向量库维度等；
- `spring.ai.openai` 默认模型源：`base-url` 必须是完整 API 根（需含 `/v1`，如 `https://dashscope.aliyuncs.com/compatible-mode/v1`）、`api-key`、对话与向量（embedding）模型名。

### 4. 配置模型源与 Agent 模型

启动后在「系统设置」页面按需新增更多模型源（OpenAI 兼容 API），并为各 Agent 配置模型与温度——存于 `model_provider` / `agent_config` 表，支持热切换。

### 5. 启动后端

要求 JDK 21：

```bash
./mvnw spring-boot:run
```

### 6. 启动前端

```bash
cd frontend && npm install && npm run dev
```

访问 http://localhost:3000

## 功能页面

| 页面 | 说明 |
|------|------|
| 智能分析 | 选择股票与分析步骤，实时查看流水线执行进度、K 线与决策概览、研报全文 |
| 行情数据 | 多级别 K 线、技术指标、市场情绪、财联社快讯 |
| 模拟交易 | 账户总览、持仓盈亏、买入卖出、一键执行分析决策 |
| 历史报告 | 分析报告归档、决策复盘与人工反思 |
| 流水线 | 可视化编辑分析流水线节点与提示词模板 |
| 经验库 | 语义搜索向量记忆中的情境与教训 |
| 投研顾问 | 与 AI 顾问多轮对话，实时调用工具辅助决策 |
| 系统设置 | 模型源管理、全局默认模型、投研顾问模型配置 |

## 项目结构

```
src/main/java/com/tradingagents/
├── api/            # REST API + SSE + 分析编排入口（AnalysisService）+ JPA
├── core/graph/     # SAA StateGraph 单图编排（动态流水线 / fork-join 并发 / 断点 resume / token 计量）
├── core/state|event/  # AgentState（图状态输入载体）/ GraphEvent（SSE 事件）
├── tools/          # 工具体系：registry（@ToolCatalog 花名册 + GET /api/tools）+ 七族 CN 移植工具（行情/基本面/新闻/情绪/指数/资金/筹码）+ support（交易日回退/手写指标库/统一错误）
├── agent/tools/    # tool-calling 工具（财联社宏观快讯）
├── chat/           # 投研顾问对话（AdvisorAgent ReactAgent 内核 + SSE 流式 + 工具）
├── scheduler/      # 每日持仓复盘与反思
├── memory/         # 向量记忆（PgVector，两层 RAG）
├── model/          # 模型客户端动态解析（按最新配置热构建）
├── data/           # 数据层（东财/腾讯/财联社/沪深北交易所 Provider + 指标引擎 + JPA）
├── trading/        # 模拟交易
└── config/         # 应用配置

frontend/src/
├── views/          # 8 个功能页面
└── components/     # KlineChart 等组件
```

## License

Apache 2.0
