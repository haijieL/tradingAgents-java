<template>
  <div class="analysis-view">
    <!-- 输入区 -->
    <el-card class="input-card" shadow="hover">
      <div class="input-section">
        <div class="input-row">
          <el-input
            v-model="stockCode"
            placeholder="输入股票代码，如 600519 或 HK09988"
            size="large"
            class="stock-input"
            @keyup.enter="startAnalysis"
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
            :icon="TrendCharts"
            class="analyze-btn"
          >
            {{ analyzing ? '分析中...' : '开始分析' }}
          </el-button>
        </div>
      </div>
      <!-- Agent选择 -->
      <div class="agent-select-section">
        <div class="agent-select-header">
          <span class="section-label">分析步骤</span>
          <div class="toggle-btns">
            <el-button :type="isAllSelected ? 'primary' : 'default'" plain @click="selectAll">全选</el-button>
            <el-button :type="isNoneSelected ? 'primary' : 'default'" plain @click="deselectAll">全不选</el-button>
          </div>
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
      </div>
    </el-card>


    <!-- 错误提示 -->
    <el-alert v-if="errorMsg" :title="errorMsg" type="error" show-icon closable @close="errorMsg = ''" style="border-radius: 10px;" />

    <!-- K线图 + 进度面板 并排 -->
    <div v-if="showChart || events.length > 0" class="chart-progress-row">
      <el-card v-if="showChart" class="chart-card" shadow="hover" :class="{ 'has-progress': events.length > 0 }">
        <template #header>
          <div class="card-header">
            <div class="card-title-group">
              <span class="card-icon">📈</span>
              <span>K线走势 · {{ stockCode }}</span>
            </div>
            <el-tag type="info" effect="plain" round>日K · 60日</el-tag>
          </div>
        </template>
        <KlineChart :stock-code="stockCode" :days="60" />
      </el-card>

      <el-card v-if="events.length > 0" class="progress-card" shadow="hover">
        <template #header>
          <div class="card-header">
            <div class="card-title-group">
              <span class="card-icon">⚡</span>
              <span>分析进度</span>
            </div>
            <el-tag v-if="currentPhase" type="primary" effect="plain" round>{{ currentPhase }}</el-tag>
          </div>
        </template>
        <div class="progress-timeline-wrap">
          <el-timeline>
            <el-timeline-item
              v-for="(evt, idx) in events"
              :key="idx"
              :type="getEventType(evt)"
              :timestamp="formatTime(evt.timestamp)"
              placement="top"
              size="small"
            >
              <div class="event-content"
                   :class="{ clickable: evt.type === 'NODE_COMPLETE' || evt.type === 'NODE_ERROR' }"
                   @click="openOutput(evt)">
                <span class="event-node">{{ evt.nodeName }}</span>
                <el-tag v-if="evt.type === 'NODE_COMPLETE'" type="success" size="small" round>完成</el-tag>
                <el-tag v-else-if="evt.type === 'NODE_ERROR'" type="danger" size="small" round>失败</el-tag>
                <el-tag v-else-if="evt.type === 'NODE_START'" type="warning" size="small" round>执行中</el-tag>
                <el-tag v-else-if="evt.type === 'MEMORY_RECALL'" type="primary" size="small" round effect="plain">RAG</el-tag>
                <el-button v-if="(evt.type === 'NODE_COMPLETE' || evt.type === 'NODE_ERROR') && evt.data"
                           size="small" link type="primary" style="margin-left: 4px">查看</el-button>
              </div>
              <div v-if="evt.type === 'MEMORY_RECALL' && evt.data" class="memory-preview">
                <el-collapse>
                  <el-collapse-item title="查看召回的历史经验">
                    <div class="markdown-body memory-body" v-html="renderMarkdown(evt.data)"></div>
                  </el-collapse-item>
                </el-collapse>
              </div>
            </el-timeline-item>
          </el-timeline>
        </div>
      </el-card>
    </div>

    <!-- 结果面板 -->
    <div v-if="result" class="result-section">
      <!-- 最终决策 -->
      <el-card class="result-card final-decision" shadow="hover">
        <template #header>
          <div class="card-header">
            <div class="card-title-group">
              <span class="card-icon">🎯</span>
              <span>最终交易决策</span>
            </div>
            <div class="card-actions">
              <el-tag type="info" effect="plain" round>{{ result.totalDurationMs }}ms · {{ result.totalTokens }} tokens</el-tag>
              <el-button type="danger" size="small" @click="executeDecision" :loading="trading">
                按决策交易
              </el-button>
            </div>
          </div>
        </template>
        <div class="markdown-body" v-html="renderMarkdown(result.finalDecision)"></div>
      </el-card>

      <!-- 各Agent报告 -->
      <el-row :gutter="20" class="reports-grid">
        <el-col :span="12">
          <el-card shadow="hover" class="result-card report-card">
            <template #header>
              <div class="card-title-group"><span class="card-icon">📈</span><span>技术面分析</span></div>
            </template>
            <div class="markdown-body" v-html="renderMarkdown(result.marketReport)"></div>
          </el-card>
        </el-col>
        <el-col :span="12">
          <el-card shadow="hover" class="result-card report-card">
            <template #header>
              <div class="card-title-group"><span class="card-icon">📰</span><span>消息面分析</span></div>
            </template>
            <div class="markdown-body" v-html="renderMarkdown(result.newsReport)"></div>
          </el-card>
        </el-col>
        <el-col :span="12">
          <el-card shadow="hover" class="result-card report-card">
            <template #header>
              <div class="card-title-group"><span class="card-icon">💬</span><span>情绪面分析</span></div>
            </template>
            <div class="markdown-body" v-html="renderMarkdown(result.socialReport)"></div>
          </el-card>
        </el-col>
        <el-col :span="12">
          <el-card shadow="hover" class="result-card report-card">
            <template #header>
              <div class="card-title-group"><span class="card-icon">📊</span><span>基本面分析</span></div>
            </template>
            <div class="markdown-body" v-html="renderMarkdown(result.fundamentalReport)"></div>
          </el-card>
        </el-col>
      </el-row>

      <!-- 辩论裁定 + 风控审查 -->
      <el-row :gutter="20">
        <el-col :span="12">
          <el-card shadow="hover" class="result-card report-card">
            <template #header>
              <div class="card-title-group"><span class="card-icon">⚖️</span><span>辩论裁定</span></div>
            </template>
            <div class="markdown-body" v-html="renderMarkdown(result.researchDecision)"></div>
          </el-card>
        </el-col>
        <el-col :span="12">
          <el-card shadow="hover" class="result-card report-card">
            <template #header>
              <div class="card-title-group"><span class="card-icon">🛡️</span><span>风控审查</span></div>
            </template>
            <div class="markdown-body" v-html="renderMarkdown(result.tradeDecision)"></div>
          </el-card>
        </el-col>
      </el-row>
    </div>

    <!-- Agent输出查看对话框 -->
    <el-dialog v-model="outputDialog.visible" :title="outputDialog.title" width="70%" top="5vh" destroy-on-close>
      <div class="markdown-body output-dialog-body" v-html="renderMarkdown(outputDialog.content)"></div>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted, watch, nextTick } from 'vue'
import { useRoute } from 'vue-router'
import { TrendCharts, Search } from '@element-plus/icons-vue'
import { marked } from 'marked'
import axios from 'axios'
import { ElMessage } from 'element-plus'
import KlineChart from '../components/KlineChart.vue'
import * as echarts from 'echarts/core'
import { LineChart } from 'echarts/charts'
import { GridComponent, TooltipComponent, DataZoomComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
echarts.use([LineChart, GridComponent, TooltipComponent, DataZoomComponent, CanvasRenderer])

const route = useRoute()
const stockCode = ref('')
const analyzing = ref(false)
const events = ref([])
const result = ref(null)
const errorMsg = ref('')
const trading = ref(false)
const outputDialog = reactive({ visible: false, title: '', content: '' })

// 市场情绪数据
const sentimentData = ref(null)
const sentimentTrend = ref([])
const sentimentSyncing = ref(false)
const clsItems = ref([])
const clsLoading = ref(false)
const sentimentChartRef = ref(null)
let sentimentChartInstance = null

function renderSentimentChart() {
  if (!sentimentChartRef.value || sentimentTrend.value.length < 2) return
  if (!sentimentChartInstance) {
    sentimentChartInstance = echarts.init(sentimentChartRef.value)
  }
  const trend = [...sentimentTrend.value].reverse() // 旧→新
  const dates = trend.map(d => d.tradeDate.slice(5))
  const ratios = trend.map(d => parseFloat(d.upDownRatio) || 0)

  sentimentChartInstance.setOption({
    animation: false,
    tooltip: {
      trigger: 'axis',
      backgroundColor: 'rgba(255,255,255,0.95)',
      borderColor: '#e4e7ed',
      textStyle: { fontSize: 12 },
      formatter: (params) => {
        const p = params[0]
        const idx = p.dataIndex
        const item = trend[idx]
        const labelMap = { ICE_POINT: '冰点', PANIC: '恐慌', WEAK: '低迷', NEUTRAL: '均衡', ACTIVE: '活跃', EUPHORIC: '亢奋', OVERHEAT: '过热' }
        return `${p.name}<br/>涨跌比: ${p.value}<br/>情绪: ${labelMap[item.sentimentLevel] || '-'}`
      }
    },
    grid: { left: 40, right: 10, top: 10, bottom: 20 },
    xAxis: {
      type: 'category', data: dates,
      axisLabel: { fontSize: 10, color: '#909399' },
      axisLine: { lineStyle: { color: '#e4e7ed' } },
      axisTick: { show: false }
    },
    yAxis: {
      type: 'value', name: '涨跌比',
      nameTextStyle: { fontSize: 10, color: '#909399' },
      splitLine: { lineStyle: { color: '#f5f5f5', type: 'dashed' } },
      axisLabel: { fontSize: 10, color: '#909399' },
      axisLine: { show: false }
    },
    series: [{
      type: 'line', data: ratios,
      smooth: true, symbol: 'circle', symbolSize: 6,
      lineStyle: { width: 2, color: '#409eff' },
      itemStyle: { color: '#409eff' },
      areaStyle: {
        color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
          { offset: 0, color: 'rgba(64,158,255,0.15)' },
          { offset: 1, color: 'rgba(64,158,255,0.02)' }
        ])
      },
      markLine: {
        silent: true, symbol: 'none',
        lineStyle: { type: 'dashed', color: '#e6a23c', width: 1 },
        data: [
          { yAxis: 0.3, label: { formatter: '恐慌线', fontSize: 10, color: '#e6a23c' } },
          { yAxis: 1.0, label: { formatter: '均衡线', fontSize: 10, color: '#909399' }, lineStyle: { color: '#909399' } },
          { yAxis: 3.0, label: { formatter: '亢奋线', fontSize: 10, color: '#f56c6c' }, lineStyle: { color: '#f56c6c' } }
        ]
      }
    }]
  })
}

const sentimentLabel = computed(() => {
  if (!sentimentData.value?.sentimentLevel) return '未知'
  const map = { ICE_POINT: '冰点', PANIC: '恐慌', WEAK: '低迷', NEUTRAL: '均衡', ACTIVE: '活跃', EUPHORIC: '亢奋', OVERHEAT: '过热' }
  return map[sentimentData.value.sentimentLevel] || sentimentData.value.sentimentLevel
})
const sentimentTagType = computed(() => {
  const level = sentimentData.value?.sentimentLevel
  if (level === 'ICE_POINT' || level === 'PANIC') return 'danger'
  if (level === 'WEAK') return 'warning'
  if (level === 'EUPHORIC' || level === 'OVERHEAT') return 'danger'
  if (level === 'ACTIVE') return 'success'
  return 'info'
})

function ratioClass(ratio) {
  if (!ratio) return ''
  const r = parseFloat(ratio)
  if (r < 0.3) return 'text-danger'
  if (r < 0.5) return 'text-warning'
  if (r > 3) return 'text-danger'
  return 'text-info'
}
function ratioLabel(level) {
  const map = { ICE_POINT: '冰点', PANIC: '恐慌', WEAK: '低迷', NEUTRAL: '均衡', ACTIVE: '活跃', EUPHORIC: '亢奋', OVERHEAT: '过热' }
  return map[level] || ''
}

async function loadSentiment() {
  try {
    const { data } = await axios.get('/api/market/sentiment')
    sentimentData.value = data
  } catch (e) { /* ignore */ }
  try {
    const { data } = await axios.get('/api/market/sentiment/recent?days=10')
    sentimentTrend.value = data || []
    await nextTick()
    renderSentimentChart()
  } catch (e) { /* ignore */ }
}

async function loadClsTelegraph() {
  clsLoading.value = true
  try {
    const { data } = await axios.get('/api/market/cls-telegraph?count=20')
    clsItems.value = data || []
  } catch (e) { /* ignore */ } finally { clsLoading.value = false }
}

async function syncSentiment() {
  sentimentSyncing.value = true
  try {
    const { data } = await axios.post('/api/market/sentiment/sync')
    if (data.success) {
      ElMessage.success(`同步成功：涨${data.upCount} / 跌${data.downCount}`)
      await loadSentiment()
    } else {
      ElMessage.warning(data.message || '同步失败')
    }
  } catch (e) {
    ElMessage.error('同步失败')
  } finally { sentimentSyncing.value = false }
}

function openOutput(evt) {
  if ((evt.type === 'NODE_COMPLETE' || evt.type === 'NODE_ERROR') && evt.data) {
    outputDialog.title = evt.nodeName + ' - 输出详情'
    outputDialog.content = evt.data
    outputDialog.visible = true
  }
}

const agentGroups = ref([])
const allAgentIds = computed(() => agentGroups.value.flatMap(g => g.agents.map(a => a.id)))
const selectedAgents = ref([])

const isAllSelected = computed(() => selectedAgents.value.length === allAgentIds.value.length && allAgentIds.value.length > 0)
const isNoneSelected = computed(() => selectedAgents.value.length === 0)
function selectAll() { selectedAgents.value = [...allAgentIds.value] }
function deselectAll() { selectedAgents.value = [] }

async function loadPipelineNodes() {
  try {
    const { data } = await axios.get('/api/pipeline')
    const enabled = data.filter(n => n.enabled)
    // 按 stageOrder 分组
    const stageMap = new Map()
    for (const n of enabled) {
      if (!stageMap.has(n.stageOrder)) stageMap.set(n.stageOrder, [])
      stageMap.get(n.stageOrder).push(n)
    }
    const labelMap = {
      ANALYST_MARKET: '研究', ANALYST_NEWS: '研究', ANALYST_SOCIAL: '研究', ANALYST_FUNDAMENTAL: '研究',
      DEBATE: '辩论', DECISION: '决策', TRADER: '计划', RISK: '风控', CIO: '最终研报', CUSTOM: '自定义'
    }
    // 按阶段序号覆盖个别标签：第二个辩论阶段(裁判)→结论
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

const isValidCode = computed(() => {
  const c = stockCode.value.trim()
  return c.length === 6 || /^HK\d{4,5}$/i.test(c)
})
const showChart = computed(() => isValidCode.value && (events.value.length > 0 || result.value))

const currentPhase = computed(() => {
  const phaseEvents = events.value.filter(e => e.type === 'PHASE_START')
  return phaseEvents.length > 0 ? phaseEvents[phaseEvents.length - 1].nodeName : ''
})

function renderMarkdown(text) {
  if (!text) return '<p class="no-data">暂无数据</p>'
  return marked(text)
}

function getEventType(evt) {
  switch (evt.type) {
    case 'NODE_COMPLETE': return 'success'
    case 'NODE_ERROR': return 'danger'
    case 'NODE_START': return 'warning'
    case 'PHASE_START': return 'primary'
    case 'MEMORY_RECALL': return 'primary'
    default: return 'info'
  }
}

function formatTime(ts) {
  if (!ts) return ''
  return new Date(ts).toLocaleTimeString('zh-CN')
}

async function startAnalysis() {
  if (!stockCode.value || !isValidCode.value) {
    return
  }

  analyzing.value = true
  events.value = []
  result.value = null
  errorMsg.value = ''

  try {
    const response = await fetch('/api/analysis/stream', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ stockCode: stockCode.value, enabledAgents: selectedAgents.value })
    })

    if (!response.ok) {
      errorMsg.value = `请求失败: HTTP ${response.status}`
      return
    }

    const reader = response.body.getReader()
    const decoder = new TextDecoder()
    let buffer = ''
    let currentEventName = '' // 跨chunk保持事件名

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
              // 合并：找到同名的NODE_START项，原地更新状态，保留输出data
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
            console.warn('SSE JSON parse error:', e, data.slice(0, 100))
          }
          currentEventName = '' // 消费后重置
        }
      }
    }
  } catch (error) {
    console.error('Analysis failed:', error)
    errorMsg.value = `连接异常: ${error.message}`
  } finally {
    analyzing.value = false
  }
}

// ===== 断点续连 =====
async function resumeAnalysis(reportId) {
  analyzing.value = true
  events.value = []
  result.value = null
  errorMsg.value = ''

  try {
    const response = await fetch(`/api/analysis/resume/${reportId}/stream`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' }
    })

    if (!response.ok) {
      errorMsg.value = `续连请求失败: HTTP ${response.status}`
      return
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
  } catch (error) {
    console.error('Resume failed:', error)
    errorMsg.value = `续连异常: ${error.message}`
  } finally {
    analyzing.value = false
  }
}

// 页面加载时检测是否有续连参数
onMounted(() => {
  loadPipelineNodes()
  loadSentiment()
  loadClsTelegraph()
  const resumeId = route.query.resume
  const stock = route.query.stock
  if (resumeId && stock) {
    stockCode.value = stock
    resumeAnalysis(resumeId)
  }
})
</script>

<style scoped>
.analysis-view { display: flex; flex-direction: column; gap: 16px; }

/* Input Card */
.input-card { border-radius: 10px; }
.input-card :deep(.el-card__body) { padding: 20px 24px; }
.input-section { margin-bottom: 16px; }
.input-row { display: flex; gap: 12px; align-items: center; }
.stock-input { max-width: 380px; }
.analyze-btn { min-width: 120px; font-weight: 500; }

/* Agent Selection */
.agent-select-section { border-top: 1px solid rgba(255,255,255,0.08); padding-top: 18px; }
.agent-select-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 14px; }
.section-label { font-size: 14px; font-weight: 600; color: #f5f6f7; }
.toggle-btns { display: flex; gap: 8px; }
.agent-groups { display: flex; flex-direction: column; gap: 10px; }
.agent-group {
  display: flex; align-items: center; gap: 12px;
  padding: 10px 14px; border-radius: 8px;
  background: #16181d;
  border: 1px solid rgba(255,255,255,0.10);
  transition: border-color 0.2s;
}
.agent-group:hover { border-color: rgba(255,255,255,0.18); }
.group-label {
  font-size: 12px; font-weight: 600;
  min-width: 40px; text-align: center;
  padding: 3px 10px; border-radius: 4px;
  letter-spacing: 0.5px;
}
.group-研究 { background: rgba(96,165,250,0.12); color: #60a5fa; border: 1px solid rgba(96,165,250,0.25); }
.group-辩论 { background: rgba(251,191,36,0.1); color: #fbbf24; border: 1px solid rgba(251,191,36,0.25); }
.group-结论 { background: rgba(167,139,250,0.12); color: #a78bfa; border: 1px solid rgba(167,139,250,0.28); }
.group-决策 { background: rgba(52,211,153,0.1); color: #34d399; border: 1px solid rgba(52,211,153,0.25); }
.group-计划 { background: rgba(34,211,238,0.1); color: #22d3ee; border: 1px solid rgba(34,211,238,0.25); }
.group-风控 { background: rgba(248,113,113,0.1); color: #f87171; border: 1px solid rgba(248,113,113,0.25); }
.group-最终研报 { background: rgba(139,92,246,0.14); color: #c4b5fd; border: 1px solid rgba(139,92,246,0.32); }

.agent-checkbox-group { display: flex; gap: 6px; flex-wrap: wrap; }
.agent-checkbox { margin-right: 0; }
.agent-checkbox :deep(.el-checkbox__label) { font-size: 13px; padding-left: 6px; }
.agent-checkbox :deep(.el-checkbox__input) { margin-right: 2px; }

/* Chart + Progress Row */
.chart-progress-row { display: flex; gap: 16px; }
.chart-card { flex: 1; min-width: 0; border-radius: 10px; }
.chart-card.has-progress { flex: 3; }
.progress-card { flex: 2; min-width: 320px; border-radius: 10px; }
.progress-timeline-wrap { max-height: 420px; overflow-y: auto; padding-right: 4px; }

/* Sentiment + CLS Row */
.sentiment-news-row { display: flex; gap: 16px; }
.sentiment-card { flex: 1; min-width: 280px; border-radius: 10px; }
.cls-card { flex: 2; min-width: 400px; border-radius: 10px; }

.sentiment-content { padding: 4px 0; }
.sentiment-date { font-size: 12px; color: #71717a; margin-bottom: 12px; }
.sentiment-stats { display: flex; gap: 24px; margin-bottom: 16px; }
.stat-item { display: flex; flex-direction: column; align-items: center; gap: 4px; }
.stat-label { font-size: 12px; color: #71717a; }
.stat-value { font-size: 22px; font-weight: 700; }
.stat-item.up .stat-value { color: #f87171; }
.stat-item.down .stat-value { color: #34d399; }
.stat-item.flat .stat-value { color: #71717a; }
.sentiment-level { display: flex; align-items: center; gap: 12px; margin-bottom: 8px; }
.ratio-text { font-size: 13px; color: #a1a1aa; }
.sentiment-warning { font-size: 13px; padding: 4px 10px; border-radius: 6px; margin-top: 6px; }
.sentiment-warning.panic { background: rgba(248,113,113,0.1); color: #f87171; }
.sentiment-warning.euphoric { background: rgba(251,191,36,0.1); color: #fbbf24; }

.sentiment-trend { margin-top: 12px; border-top: 1px solid rgba(255,255,255,0.08); padding-top: 10px; }
.trend-title { font-size: 12px; color: #71717a; margin-bottom: 6px; font-weight: 500; }
.sentiment-chart { width: 100%; height: 180px; }
.text-danger { color: #f87171; }

.cls-list { max-height: 300px; overflow-y: auto; }
.cls-item { padding: 8px 0; border-bottom: 1px solid rgba(255,255,255,0.08); font-size: 13px; line-height: 1.5; }
.cls-item:last-child { border-bottom: none; }
.cls-item.important { background: rgba(251,191,36,0.06); margin: 0 -16px; padding: 8px 16px; border-radius: 4px; }
.cls-badge { display: inline-block; font-size: 11px; color: #fbbf24; background: rgba(251,191,36,0.12); padding: 1px 6px; border-radius: 3px; margin-right: 6px; font-weight: 600; }
.cls-time { font-size: 11px; color: #71717a; margin-right: 8px; white-space: nowrap; }
.cls-content { color: #c9cdd4; }
.cls-loading { text-align: center; color: #71717a; font-size: 13px; padding: 16px; }

/* Card headers */
.card-header { display: flex; justify-content: space-between; align-items: center; }
.card-title-group { display: flex; align-items: center; gap: 8px; font-weight: 600; font-size: 14px; color: #f5f6f7; }
.card-icon { font-size: 15px; }
.card-actions { display: flex; align-items: center; gap: 12px; }

/* Progress Card */
.progress-card :deep(.el-card__body) { padding: 16px 20px; }
.event-content { display: flex; align-items: center; gap: 6px; }
.event-node { font-weight: 500; font-size: 13px; color: #f5f6f7; }
.clickable { cursor: pointer; transition: opacity 0.2s; }
.clickable:hover { opacity: 0.7; }
.memory-preview { margin-top: 8px; }
.memory-body { max-height: 200px; font-size: 13px; }

/* Result Section */
.result-section { display: flex; flex-direction: column; gap: 16px; }
.result-card { border-radius: 10px; }
.final-decision {
  border: 1.5px solid rgba(139,92,246,0.4) !important;
  background: rgba(139,92,246,0.04) !important;
}
.report-card :deep(.el-card__header) { padding: 12px 20px; border-bottom: 1px solid rgba(255,255,255,0.08); }
.reports-grid { margin-bottom: 0; }

/* Markdown */
.markdown-body { font-size: 14px; line-height: 1.7; max-height: 400px; overflow-y: auto; color: #c9cdd4; }
.markdown-body :deep(h1), .markdown-body :deep(h2), .markdown-body :deep(h3) { margin: 12px 0 8px; color: #f5f6f7; }
.markdown-body :deep(table) { border-collapse: collapse; width: 100%; margin: 8px 0; }
.markdown-body :deep(th), .markdown-body :deep(td) { border: 1px solid rgba(255,255,255,0.10); padding: 6px 10px; font-size: 13px; }
.markdown-body :deep(th) { background: #16181d; font-weight: 600; color: #a1a1aa; }
.no-data { color: #71717a; font-style: italic; }

/* Dialog */
.output-dialog-body { max-height: 65vh; overflow-y: auto; font-size: 14px; line-height: 1.7; color: #c9cdd4; }
.output-dialog-body :deep(table) { border-collapse: collapse; width: 100%; margin: 8px 0; }
.output-dialog-body :deep(th), .output-dialog-body :deep(td) { border: 1px solid rgba(255,255,255,0.10); padding: 6px 10px; font-size: 13px; }
.output-dialog-body :deep(th) { background: #16181d; }

/* ===== 响应式 ===== */
@media (max-width: 1024px) {
  .stock-input { max-width: 300px; }
}
@media (max-width: 768px) {
  .input-row { flex-wrap: wrap; }
  .stock-input { max-width: 100%; flex: 1; }
  .analyze-btn { width: 100%; }
  .chart-progress-row { flex-direction: column; }
  .sentiment-news-row { flex-direction: column; }
  .progress-card { min-width: unset; }
  .agent-group { flex-wrap: wrap; }
  .card-actions { flex-wrap: wrap; gap: 8px; }
  :deep(.el-col) { margin-bottom: 12px; }
}
</style>
