<template>
  <div class="analysis-view">
    <!-- 输入行 -->
    <div class="input-row">
      <el-input
        v-model="stockCode"
        placeholder="输入股票代码，如 600519 或 HK09988"
        size="large"
        class="stock-input"
        @keyup.enter="startAnalysis"
        @update:model-value="inputError = ''"
        :disabled="analyzing"
      >
        <template #prefix>
          <el-icon><Search /></el-icon>
        </template>
      </el-input>
      <el-button
        type="primary"
        size="large"
        :loading="analyzing"
        @click="startAnalysis"
        class="analyze-btn"
      >
        {{ analyzing ? '分析中...' : '开始分析' }}
      </el-button>
      <div class="steps-summary">
        已启用 {{ selectedAgents.length }} / {{ allAgentIds.length }} 个分析步骤 ·
        <el-button link type="primary" @click="stepsOpen = true">自定义</el-button>
      </div>
    </div>
    <div v-if="inputError && !analyzing" class="input-error" role="alert">{{ inputError }}</div>

    <!-- 分析步骤配置抽屉 -->
    <el-drawer v-model="stepsOpen" title="分析步骤" size="620px">
      <div class="steps-toolbar">
        <el-button size="small" @click="selectAll">全选</el-button>
        <el-button size="small" @click="deselectAll">全不选</el-button>
      </div>
      <div class="agent-groups">
        <div class="agent-group" v-for="group in agentGroups" :key="group.label">
          <span class="group-label" :class="'group-' + group.label">{{ group.label }}</span>
          <el-checkbox-group v-model="selectedAgents" class="agent-checkbox-group">
            <el-checkbox v-for="a in group.agents" :key="a.id" :value="a.id" :label="a.name"
              class="agent-checkbox" />
          </el-checkbox-group>
        </div>
      </div>
    </el-drawer>

    <!-- 错误提示 -->
    <el-alert v-if="errorMsg" :title="errorMsg" type="error" show-icon closable @close="errorMsg = ''" />

    <!-- 进度阶段条 -->
    <div v-if="events.length > 0" class="progress-strip">
      <div class="phase-track">
        <div v-for="(p, i) in phaseChips" :key="p.name + i" class="phase-chip" :class="p.state">
          <span class="phase-dot"></span>{{ p.name }}
        </div>
      </div>
      <div class="progress-meta">
        <span class="status-text" :class="{ running: analyzing }">{{ progressLabel }}</span>
        <el-button link type="primary" @click="detailOpen = true">执行详情</el-button>
      </div>
    </div>

    <!-- 执行详情抽屉 -->
    <el-drawer v-model="detailOpen" title="执行详情" size="680px">
      <div class="event-list">
        <div v-for="(evt, idx) in timelineEvents" :key="idx"
             class="event-item" :class="{ 'phase-row': evt.phase }">
          <div class="event-line">
            <span class="event-time">{{ formatTime(evt.timestamp) }}</span>
            <span class="event-node"
                  :class="{ clickable: evt.type === 'NODE_COMPLETE' || evt.type === 'NODE_ERROR' }"
                  role="button"
                  :tabindex="evt.type === 'NODE_COMPLETE' || evt.type === 'NODE_ERROR' ? 0 : -1"
                  @click="openOutput(evt)"
                  @keydown.enter="openOutput(evt)">{{ evt.nodeName }}</span>
            <el-tag v-if="evt.type === 'NODE_COMPLETE'" type="success" size="small" round>完成</el-tag>
            <el-tag v-else-if="evt.type === 'NODE_ERROR'" type="danger" size="small" round>失败</el-tag>
            <el-tag v-else-if="evt.type === 'NODE_START'" type="warning" size="small" round>执行中</el-tag>
            <el-tag v-else-if="evt.type === 'MEMORY_RECALL'" type="primary" size="small" round effect="plain">RAG</el-tag>
            <el-tag v-else-if="evt.type === 'DATA_WARNING'" type="warning" size="small" round effect="plain">警告</el-tag>
            <el-button v-if="(evt.type === 'NODE_COMPLETE' || evt.type === 'NODE_ERROR') && evt.data"
                       size="small" link type="primary" @click="openOutput(evt)">查看</el-button>
          </div>
          <div v-if="evt.type === 'MEMORY_RECALL' && evt.data" class="memory-preview">
            <el-collapse>
              <el-collapse-item title="查看召回的历史经验">
                <div class="markdown-body memory-body" v-html="renderMarkdown(evt.data)"></div>
              </el-collapse-item>
            </el-collapse>
          </div>
        </div>
      </div>
    </el-drawer>

    <!-- K线 + 决策概览 -->
    <div v-if="showChart || result" class="market-row" :class="{ 'no-side': !result }">
      <div v-if="showChart" class="chart-col">
        <div class="chart-caption">
          K线走势 · {{ stockCode }}
          <span class="caption-tag">日K · 60日</span>
        </div>
        <KlineChart :stock-code="stockCode" :days="60" />
      </div>

      <aside v-if="result" class="decision-side">
        <div class="side-heading">决策概览</div>
        <div class="decision-word" :class="'tone-' + decision.tone">{{ decision.label }}</div>
        <div class="side-fields">
          <div class="field-row"><span>标的</span><b>{{ stockCode }}</b></div>
          <div class="field-row"><span>耗时</span><b>{{ durationText }}</b></div>
          <div class="field-row"><span>Token</span><b>{{ result.totalTokens ?? '-' }}</b></div>
        </div>
        <el-button class="trade-btn" type="primary" @click="executeDecision" :loading="trading">
          按决策交易
        </el-button>
      </aside>
    </div>

    <!-- 研报长文 -->
    <div v-if="result" class="reports-block">
      <nav class="report-anchor">
        <button v-for="sec in reportSections" :key="sec.key"
                :class="{ active: activeSection === sec.key }"
                @click="scrollToSection(sec.key)">{{ sec.label }}</button>
      </nav>
      <section v-for="sec in reportSections" :key="sec.key" :id="'report-' + sec.key" class="report-section">
        <h3 class="section-heading">{{ sec.label }}</h3>
        <div class="markdown-body" v-html="renderMarkdown(sec.content)"></div>
      </section>
    </div>

    <!-- Agent输出查看对话框 -->
    <el-dialog v-model="outputDialog.visible" :title="outputDialog.title" width="70%" top="5vh" destroy-on-close>
      <div class="markdown-body output-dialog-body" v-html="renderMarkdown(outputDialog.content)"></div>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import { Search } from '@element-plus/icons-vue'
import { marked } from 'marked'
import axios from 'axios'
import { ElMessage } from 'element-plus'
import KlineChart from '../components/KlineChart.vue'

const route = useRoute()
const stockCode = ref('')
const analyzing = ref(false)
const events = ref([])
const result = ref(null)
const errorMsg = ref('')
const inputError = ref('')
const trading = ref(false)
const outputDialog = reactive({ visible: false, title: '', content: '' })
const stepsOpen = ref(false)
const detailOpen = ref(false)
const activeSection = ref('final')

function renderMarkdown(text) {
  if (!text) return '<p class="no-data">暂无数据</p>'
  return marked(text)
}

function openOutput(evt) {
  if ((evt.type === 'NODE_COMPLETE' || evt.type === 'NODE_ERROR') && evt.data) {
    outputDialog.title = evt.nodeName + ' - 输出详情'
    outputDialog.content = evt.data
    outputDialog.visible = true
  }
}

// ===== 分析步骤配置 =====
const agentGroups = ref([])
const allAgentIds = computed(() => agentGroups.value.flatMap(g => g.agents.map(a => a.id)))
const selectedAgents = ref([])

function selectAll() { selectedAgents.value = [...allAgentIds.value] }
function deselectAll() { selectedAgents.value = [] }

async function loadPipelineNodes() {
  try {
    const { data } = await axios.get('/api/pipeline')
    const enabled = data.filter(n => n.enabled)
    const stageMap = new Map()
    for (const n of enabled) {
      if (!stageMap.has(n.stageOrder)) stageMap.set(n.stageOrder, [])
      stageMap.get(n.stageOrder).push(n)
    }
    const labelMap = {
      ANALYST_MARKET: '研究', ANALYST_NEWS: '研究', ANALYST_SOCIAL: '研究', ANALYST_FUNDAMENTAL: '研究',
      DEBATE: '辩论', DECISION: '决策', TRADER: '计划', RISK: '风控', CIO: '最终研报', CUSTOM: '自定义'
    }
    // 阶段序号覆盖个别标签：第二个辩论阶段(裁判)归入结论
    const stageLabelOverride = { 3: '结论' }
    agentGroups.value = [...stageMap.entries()]
      .sort((a, b) => a[0] - b[0])
      .map(([stageOrder, nodes]) => ({
        label: stageLabelOverride[stageOrder] || labelMap[nodes[0].contextType] || '阶段' + stageOrder,
        agents: nodes.map(n => ({ id: n.nodeKey, name: n.displayName }))
      }))
    selectedAgents.value = enabled.map(n => n.nodeKey)
  } catch (e) { /* ignore */ }
}

// ===== 决策概览 =====
const DECISION_PATTERNS = [
  { re: /买入|做多|增持/, label: '买入', tone: 'up' },
  { re: /卖出|做空|减持/, label: '卖出', tone: 'down' },
  { re: /持有|观望|空仓/, label: '持有', tone: 'hold' }
]
const decision = computed(() => {
  // 决策词优先取最终决策正文；部分流水线将其落在投资决策(researchDecision)里
  const r = result.value || {}
  const text = r.finalDecision || r.researchDecision || ''
  for (const p of DECISION_PATTERNS) {
    if (p.re.test(text)) return { label: p.label, tone: p.tone }
  }
  return { label: '—', tone: 'neutral' }
})
const durationText = computed(() => {
  const ms = result.value?.totalDurationMs
  if (!ms) return '-'
  return (ms / 1000).toFixed(1) + 's'
})

// ===== 研报长文 =====
const reportSections = computed(() => {
  const r = result.value
  if (!r) return []
  // 决策词可能落在 researchDecision（部分流水线不产出 finalDecision），首节兜底避免打开即空
  return [
    { key: 'final', label: '最终决策', content: r.finalDecision || r.researchDecision },
    { key: 'market', label: '技术面', content: r.marketReport },
    { key: 'news', label: '消息面', content: r.newsReport },
    { key: 'social', label: '情绪面', content: r.socialReport },
    { key: 'fundamental', label: '基本面', content: r.fundamentalReport },
    { key: 'debate', label: '辩论裁定', content: r.researchDecision },
    { key: 'risk', label: '风控审查', content: r.tradeDecision }
  ]
})

function scrollToSection(key) {
  activeSection.value = key
  const el = document.getElementById('report-' + key)
  if (el) el.scrollIntoView({ block: 'start' })
}

// ===== 进度阶段条 =====
const isValidCode = computed(() => {
  const c = stockCode.value.trim()
  return c.length === 6 || /^HK\d{4,5}$/i.test(c)
})
const showChart = computed(() => isValidCode.value && (events.value.length > 0 || result.value))

const phaseChips = computed(() => {
  const list = []
  for (const evt of events.value) {
    if (evt.type === 'PHASE_START') {
      list.push({ name: evt.nodeName, state: 'running' })
    } else if (evt.type === 'PHASE_COMPLETE') {
      const idx = list.map(p => p.name).lastIndexOf(evt.nodeName)
      if (idx >= 0) list[idx].state = 'done'
    } else if (evt.type === 'NODE_ERROR' || evt.type === 'GRAPH_ERROR') {
      const idx = list.map(p => p.state).lastIndexOf('running')
      if (idx >= 0) list[idx].state = 'error'
    }
  }
  if (result.value) {
    for (const p of list) if (p.state === 'running') p.state = 'done'
  }
  return list
})

// 执行详情时间线：单节点阶段的屏障事件并入节点行（阶段名即节点名，无「等N个」后缀），
// 多节点阶段出口屏障不单列，仅保留入口屏障作分组行
const timelineEvents = computed(() =>
  events.value
    .filter(evt => {
      if (evt.type === 'PHASE_COMPLETE') return false
      if (evt.type === 'PHASE_START') return / 等\d+个$/.test(evt.nodeName || '')
      return true
    })
    .map(evt => (evt.type === 'PHASE_START' ? { ...evt, phase: true } : evt))
)

const progressLabel = computed(() => {
  if (result.value) return `分析完成 · ${durationText.value} · ${result.value.totalTokens ?? '-'} tokens`
  if (events.value.some(e => e.type === 'GRAPH_ERROR')) return '执行出错'
  const running = [...events.value].reverse().find(e => e.type === 'NODE_START')
  if (running) return `正在执行：${running.nodeName}`
  return '正在准备数据…'
})

function formatTime(ts) {
  if (!ts) return ''
  return new Date(ts).toLocaleTimeString('zh-CN')
}

// ===== 分析执行（SSE） =====
// 事件名与载荷类型由后端 GraphEvent.EventType 约定，RESULT 为终态全量
async function consumeAnalysisStream(url, body) {
  const response = await fetch(url, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: body ? JSON.stringify(body) : undefined
  })
  if (!response.ok) {
    throw new Error(`HTTP ${response.status}`)
  }

  const reader = response.body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''
  let currentEventName = ''

  while (true) {
    const { done, value } = await reader.read()
    if (done) break

    buffer += decoder.decode(value, { stream: true })
    const lines = buffer.split('\n')
    buffer = lines.pop() || ''

    for (const line of lines) {
      if (line.startsWith('event:')) {
        currentEventName = line.slice(6).trim()
      } else if (line.startsWith('data:')) {
        const data = line.slice(5).trim()
        if (!data) continue
        try {
          const parsed = JSON.parse(data)
          if (currentEventName === 'RESULT') {
            result.value = parsed
          } else if (parsed.type === 'NODE_COMPLETE' || parsed.type === 'NODE_ERROR') {
            // 同节点的 NODE_START 原地翻转为终态，保留其输出 data
            const idx = events.value.findIndex(
              e => e.nodeId === parsed.nodeId && e.type === 'NODE_START' && e.nodeName === parsed.nodeName
            )
            if (idx >= 0) {
              events.value[idx] = { ...events.value[idx], type: parsed.type, timestamp: parsed.timestamp, data: parsed.data }
            } else {
              events.value.push(parsed)
            }
          } else {
            events.value.push(parsed)
          }
        } catch (e) {
          console.warn('SSE JSON parse error:', e)
        }
        currentEventName = ''
      }
    }
  }
}

async function startAnalysis() {
  if (!stockCode.value.trim()) {
    inputError.value = '请输入股票代码'
    return
  }
  if (!isValidCode.value) {
    inputError.value = '代码格式不正确：A股为 6 位数字，港股为 HK + 4~5 位数字（如 600519、HK09988）'
    return
  }

  analyzing.value = true
  events.value = []
  result.value = null
  errorMsg.value = ''
  inputError.value = ''
  activeSection.value = 'final'

  try {
    await consumeAnalysisStream('/api/analysis/stream', {
      stockCode: stockCode.value,
      enabledAgents: selectedAgents.value
    })
  } catch (error) {
    console.error('Analysis failed:', error)
    errorMsg.value = error instanceof TypeError
      ? '网络连接中断，请确认后端服务已启动后重试'
      : `连接异常: ${error.message}`
  } finally {
    analyzing.value = false
  }
}

async function resumeAnalysis(reportId) {
  analyzing.value = true
  events.value = []
  result.value = null
  errorMsg.value = ''
  activeSection.value = 'final'

  try {
    await consumeAnalysisStream(`/api/analysis/resume/${reportId}/stream`)
  } catch (error) {
    console.error('Resume failed:', error)
    errorMsg.value = error instanceof TypeError
      ? '网络连接中断，请确认后端服务已启动后重试'
      : `续连异常: ${error.message}`
  } finally {
    analyzing.value = false
  }
}

async function executeDecision() {
  if (!result.value || !result.value.reportId) return
  trading.value = true
  try {
    const { data } = await axios.post(`/api/trading/execute-decision/${result.value.reportId}?accountId=1`)
    if (data.error) {
      ElMessage.error(data.error)
    } else {
      ElMessage.success(data.message || '交易已执行')
    }
  } catch (e) {
    ElMessage.error(e.response?.data?.error || '交易执行失败')
  } finally {
    trading.value = false
  }
}

onMounted(() => {
  loadPipelineNodes()
  const resumeId = route.query.resume
  const stock = route.query.stock
  if (resumeId && stock) {
    stockCode.value = stock
    resumeAnalysis(resumeId)
  }
})
</script>

<style scoped>
.analysis-view { display: flex; flex-direction: column; gap: 18px; }

/* 输入行 */
.input-row { display: flex; gap: 12px; align-items: center; flex-wrap: wrap; }
.stock-input { max-width: 380px; }
.analyze-btn { min-width: 110px; }
.steps-summary { margin-left: auto; font-size: 13px; color: var(--text-3); }
.input-error { font-size: 13px; color: var(--danger); margin-top: -6px; }

/* 步骤抽屉 */
.steps-toolbar { display: flex; gap: 8px; margin-bottom: 16px; }
.agent-groups { display: flex; flex-direction: column; gap: 14px; }
.agent-group { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.group-label {
  font-size: 12px; font-weight: 600;
  min-width: 40px; text-align: center;
  padding: 3px 10px; border-radius: 4px;
  letter-spacing: 0.5px;
}
.group-研究 { background: rgba(59,130,246,.10); color: #2563eb; }
.group-辩论 { background: rgba(245,158,11,.12); color: #b45309; }
.group-结论 { background: rgba(124,92,252,.10); color: #6d4aff; }
.group-决策 { background: rgba(22,163,74,.10); color: #15803d; }
.group-计划 { background: rgba(8,145,178,.10); color: #0e7490; }
.group-风控 { background: rgba(220,38,38,.08); color: #b91c1c; }
.group-最终研报 { background: rgba(99,102,241,.10); color: #4f46e5; }
.group-自定义 { background: var(--surface-2); color: var(--text-3); }
.agent-checkbox-group { display: flex; gap: 6px; flex-wrap: wrap; }
.agent-checkbox { margin-right: 0; }
.agent-checkbox :deep(.el-checkbox__label) { font-size: 13px; padding-left: 6px; }

/* 进度阶段条 */
.progress-strip { border-bottom: 1px solid var(--line); padding-bottom: 12px; }
.phase-track { display: flex; align-items: center; gap: 20px; flex-wrap: wrap; }
.phase-chip {
  display: inline-flex; align-items: center; gap: 7px;
  font-size: 13px; color: var(--text-3);
}
.phase-dot { width: 8px; height: 8px; border-radius: 50%; background: var(--border-strong); flex-shrink: 0; }
.phase-chip.done { color: var(--text-2); }
.phase-chip.done .phase-dot { background: var(--success); }
.phase-chip.running { color: var(--accent-text); font-weight: 500; }
.phase-chip.running .phase-dot {
  background: var(--accent);
  animation: phase-pulse 1.2s ease-in-out infinite;
}
.phase-chip.error { color: var(--danger); font-weight: 500; }
.phase-chip.error .phase-dot { background: var(--danger); }
@keyframes phase-pulse {
  0%, 100% { box-shadow: 0 0 0 0 rgba(59, 130, 246, 0.35); }
  50% { box-shadow: 0 0 0 5px rgba(59, 130, 246, 0.12); }
}
.progress-meta {
  display: flex; align-items: center; justify-content: space-between;
  margin-top: 10px; font-size: 13px;
}
.status-text { color: var(--text-3); }
.status-text.running { color: var(--accent-text); }

/* 执行详情抽屉 */
.event-list { display: flex; flex-direction: column; }
.event-item { padding: 10px 0; border-bottom: 1px solid var(--line); }
.event-item.phase-row { border-bottom: none; padding: 14px 0 2px; }
.event-item.phase-row .event-node { color: var(--text-3); }
.event-line { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.event-time { font-size: 12px; color: var(--text-3); min-width: 70px; }
.event-node { font-size: 13px; font-weight: 500; color: var(--text); }
.event-node.clickable { cursor: pointer; }
.event-node.clickable:hover { color: var(--accent-text); }
.event-node.clickable:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; border-radius: 2px; }
.memory-preview { margin-top: 8px; }
.memory-body { max-height: 220px; overflow-y: auto; font-size: 13px; }

/* K线 + 决策概览 */
.market-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 272px;
  gap: 24px;
  align-items: start;
}
.market-row.no-side { grid-template-columns: minmax(0, 1fr); }
.chart-caption { font-size: 13px; font-weight: 600; color: var(--text); margin-bottom: 8px; }
.caption-tag { font-weight: 400; color: var(--text-3); margin-left: 8px; }

.decision-side { border-left: 1px solid var(--line); padding: 4px 0 0 24px; }
.side-heading {
  font-size: 13px; font-weight: 600; color: var(--text);
  padding-bottom: 10px; border-bottom: 1px solid var(--line);
}
.decision-word { font-size: 34px; font-weight: 700; margin: 16px 0 18px; line-height: 1; }
.tone-up { color: var(--up); }
.tone-down { color: var(--down); }
.tone-hold { color: var(--warning); }
.tone-neutral { color: var(--text-3); }
.side-fields { display: flex; flex-direction: column; }
.field-row {
  display: flex; justify-content: space-between; align-items: center;
  padding: 9px 0; border-bottom: 1px solid var(--line);
  font-size: 13px;
}
.field-row span { color: var(--text-3); }
.field-row b { color: var(--text); font-weight: 500; }
.trade-btn { width: 100%; margin-top: 18px; }

/* 研报长文 */
.reports-block { display: flex; flex-direction: column; gap: 0; }
.report-anchor {
  position: sticky; top: 52px; z-index: 10;
  display: flex; gap: 4px; flex-wrap: wrap;
  background: var(--bg);
  border-bottom: 1px solid var(--line);
  padding: 6px 0;
}
.report-anchor button {
  appearance: none; border: none; background: transparent; cursor: pointer;
  font-size: 13px; color: var(--text-3);
  padding: 6px 12px; border-radius: 6px;
  border-bottom: 2px solid transparent;
}
.report-anchor button:hover { color: var(--text); background: var(--surface-2); }
.report-anchor button.active {
  color: var(--accent); font-weight: 500;
  border-bottom-color: var(--accent);
  background: transparent;
  border-radius: 6px 6px 0 0;
}
.report-section {
  padding: 18px 0 8px;
  scroll-margin-top: 72px;
  max-width: 860px;
}
.section-heading {
  font-size: 13px; font-weight: 600; color: var(--text);
  padding-bottom: 8px; margin-bottom: 14px;
  border-bottom: 1px solid var(--line);
}

/* 输出对话框 */
.output-dialog-body { max-height: 65vh; overflow-y: auto; }

/* ===== 响应式 ===== */
@media (max-width: 1024px) {
  .stock-input { max-width: 300px; }
  .market-row { grid-template-columns: minmax(0, 1fr); }
  .decision-side { border-left: none; border-top: 1px solid var(--line); padding: 16px 0 0; }
}
@media (max-width: 768px) {
  .stock-input { max-width: 100%; flex: 1; }
  .analyze-btn { width: 100%; }
  .steps-summary { margin-left: 0; width: 100%; }
  .phase-track { gap: 12px; }
  .report-anchor { position: static; overflow-x: auto; flex-wrap: nowrap; }
  .report-anchor button { white-space: nowrap; }
}
</style>
