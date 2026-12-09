<template>
  <div class="market-data">
    <!-- 股票列表 + K线 一体 -->
    <section class="kline-section">
      <div class="stock-sidebar">
        <div class="sidebar-header">
          <span class="section-title">已注册股票</span>
          <el-button size="small" text type="primary" @click="loadStocks">刷新</el-button>
        </div>
        <div class="stock-list">
          <div
            v-for="s in stocks" :key="s.code"
            class="stock-item"
            :class="{ active: selectedStock && selectedStock.code === s.code }"
            role="button" tabindex="0"
            :aria-label="`查看 ${s.name}（${s.code}）K线`"
            @click="selectStock(s)"
            @keydown.enter="selectStock(s)"
            @keydown.space.prevent="selectStock(s)"
          >
            <div class="stock-info">
              <span class="stock-name">{{ s.name }}</span>
              <span class="stock-code">{{ s.code }} · {{ s.market }}</span>
            </div>
            <el-button size="small" text type="primary" @click.stop="syncStock(s.code)" class="sync-btn">同步</el-button>
          </div>
          <el-empty v-if="stocks.length === 0" description="暂无股票" :image-size="48" />
        </div>
      </div>
      <div class="chart-area">
        <div class="chart-header" v-if="selectedStock">
          <span class="chart-title">{{ selectedStock.name }} <span class="chart-code">{{ selectedStock.code }}</span></span>
          <el-radio-group v-model="period" size="small" @change="loadChart">
            <el-radio-button value="daily">日K</el-radio-button>
            <el-radio-button value="weekly">周K</el-radio-button>
            <el-radio-button value="monthly">月K</el-radio-button>
          </el-radio-group>
        </div>
        <div class="chart-container" role="img" :aria-label="chartAria">
          <v-chart v-if="chartOption" :option="chartOption" autoresize theme="app-light" class="chart" />
          <el-empty v-else :description="selectedStock ? '暂无K线数据，请先同步' : '选择左侧股票查看K线'" :image-size="72" />
        </div>
      </div>
    </section>

    <!-- 情绪 / 快讯 双栏 -->
    <div class="info-row">
      <section class="info-col">
        <div class="section-head">
          <h3 class="section-title">市场情绪</h3>
          <el-button size="small" type="primary" text @click="syncSentiment" :loading="sentimentSyncing">同步</el-button>
        </div>
        <div v-if="sentimentData" class="sentiment-content">
          <div class="sentiment-date">{{ sentimentData.tradeDate }}</div>
          <div class="sentiment-stats">
            <div class="stat-item up">
              <span class="stat-label">上涨</span>
              <span class="stat-value">{{ sentimentData.upCount }}</span>
            </div>
            <div class="stat-item down">
              <span class="stat-label">下跌</span>
              <span class="stat-value">{{ sentimentData.downCount }}</span>
            </div>
            <div class="stat-item flat">
              <span class="stat-label">平盘</span>
              <span class="stat-value">{{ sentimentData.flatCount }}</span>
            </div>
          </div>
          <div class="sentiment-level">
            <el-tag :type="sentimentTagType" effect="plain" round size="large">
              {{ sentimentLabel }}
            </el-tag>
            <span v-if="sentimentData.upDownRatio" class="ratio-text">
              涨跌比 {{ sentimentData.upDownRatio }}
            </span>
          </div>
          <div v-if="sentimentData.consecutivePanicDays > 0" class="sentiment-warning panic">
            连续恐慌 {{ sentimentData.consecutivePanicDays }} 天
          </div>
          <div v-if="sentimentData.consecutiveEuphoricDays > 0" class="sentiment-warning euphoric">
            连续亢奋 {{ sentimentData.consecutiveEuphoricDays }} 天
          </div>
          <div v-if="sentimentTrend.length > 1" class="sentiment-trend">
            <div class="trend-title">近{{ sentimentTrend.length }}日涨跌比趋势</div>
            <div ref="sentimentChartRef" class="sentiment-chart" role="img" aria-label="近10日涨跌比趋势折线图"></div>
          </div>
        </div>
        <el-empty v-else description="暂无情绪数据，点击同步获取" :image-size="48" />
      </section>

      <section class="info-col">
        <div class="section-head">
          <h3 class="section-title">财联社快讯</h3>
          <el-button size="small" type="primary" text @click="loadClsTelegraph" :loading="clsLoading">刷新</el-button>
        </div>
        <div class="cls-list">
          <div v-for="(item, idx) in clsItems" :key="idx" class="cls-item" :class="{ important: item.level === 'S' }">
            <span v-if="item.level === 'S'" class="cls-badge">重要</span>
            <span class="cls-time">{{ item.time }}</span>
            <span class="cls-content">{{ item.content }}</span>
          </div>
          <el-empty v-if="clsItems.length === 0 && !clsLoading" description="暂无快讯" :image-size="40" />
          <div v-if="clsLoading" class="cls-loading">加载中...</div>
        </div>
      </section>
    </div>
  </div>
</template>

<script setup>
import { ref, onMounted, computed, nextTick } from 'vue'
import * as echarts from 'echarts/core'
import { CanvasRenderer } from 'echarts/renderers'
import { CandlestickChart, BarChart, LineChart } from 'echarts/charts'
import {
  TitleComponent, TooltipComponent, GridComponent,
  DataZoomComponent, LegendComponent
} from 'echarts/components'
import VChart from 'vue-echarts'
import axios from 'axios'
import { ElMessage } from 'element-plus'
import { registerAppTheme, CHART_UP, CHART_DOWN, CHART_ACCENT } from '../utils/chartTheme'

registerAppTheme()

echarts.use([
  CanvasRenderer, CandlestickChart, BarChart, LineChart,
  TitleComponent, TooltipComponent, GridComponent,
  DataZoomComponent, LegendComponent
])

const stocks = ref([])
const selectedStock = ref(null)
const period = ref('daily')
const chartOption = ref(null)
const chartAria = ref('')

// 市场情绪数据
const sentimentData = ref(null)
const sentimentTrend = ref([])
const sentimentSyncing = ref(false)
const clsItems = ref([])
const clsLoading = ref(false)
const sentimentChartRef = ref(null)
let sentimentChartInstance = null

const sentimentLabel = computed(() => {
  if (!sentimentData.value?.sentimentLevel) return '未知'
  const map = { ICE_POINT: '冰点', COLD: '冰点', PANIC: '恐慌', WEAK: '低迷', NEUTRAL: '均衡', ACTIVE: '活跃', EUPHORIC: '亢奋', OVERHEAT: '过热' }
  return map[sentimentData.value.sentimentLevel] || sentimentData.value.sentimentLevel
})
const sentimentTagType = computed(() => {
  const level = sentimentData.value?.sentimentLevel
  if (level === 'ICE_POINT' || level === 'COLD' || level === 'PANIC') return 'danger'
  if (level === 'WEAK') return 'warning'
  if (level === 'EUPHORIC' || level === 'OVERHEAT') return 'danger'
  if (level === 'ACTIVE') return 'success'
  return 'info'
})

function renderSentimentChart() {
  if (!sentimentChartRef.value || sentimentTrend.value.length < 2) return
  if (!sentimentChartInstance) {
    sentimentChartInstance = echarts.init(sentimentChartRef.value, 'app-light')
  }
  const trend = [...sentimentTrend.value].reverse()
  const dates = trend.map(d => d.tradeDate.slice(5))
  const ratios = trend.map(d => parseFloat(d.upDownRatio) || 0)

  sentimentChartInstance.setOption({
    animation: false,
    tooltip: {
      trigger: 'axis',
      formatter: (params) => {
        const p = params[0]
        const idx = p.dataIndex
        const item = trend[idx]
        const labelMap = { ICE_POINT: '冰点', COLD: '冰点', PANIC: '恐慌', WEAK: '低迷', NEUTRAL: '均衡', ACTIVE: '活跃', EUPHORIC: '亢奋', OVERHEAT: '过热' }
        return `${p.name}<br/>涨跌比：${p.value}<br/>情绪：${labelMap[item.sentimentLevel] || '-'}`
      }
    },
    grid: { left: 40, right: 10, top: 10, bottom: 20 },
    xAxis: {
      type: 'category', data: dates,
      axisTick: { show: false }
    },
    yAxis: {
      type: 'value', name: '涨跌比',
      nameTextStyle: { fontSize: 12 }
    },
    series: [{
      type: 'line', data: ratios,
      smooth: true, symbol: 'circle', symbolSize: 6,
      lineStyle: { width: 2, color: CHART_ACCENT },
      itemStyle: { color: CHART_ACCENT },
      areaStyle: {
        color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
          { offset: 0, color: 'rgba(59,130,246,0.15)' },
          { offset: 1, color: 'rgba(59,130,246,0.02)' }
        ])
      },
      markLine: {
        silent: true, symbol: 'none',
        lineStyle: { type: 'dashed', color: '#d97706', width: 1 },
        data: [
          { yAxis: 0.3, label: { formatter: '恐慌线', fontSize: 12, color: CHART_UP }, lineStyle: { color: CHART_UP } },
          { yAxis: 1.0, label: { formatter: '均衡线', fontSize: 12, color: '#667085' }, lineStyle: { color: '#667085' } },
          { yAxis: 3.0, label: { formatter: '亢奋线', fontSize: 12, color: '#d97706' }, lineStyle: { color: '#d97706' } }
        ]
      }
    }]
  })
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
    const { data } = await axios.get('/api/market/cls-telegraph?count=50')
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

async function loadStocks() {
  try {
    const { data } = await axios.get('/api/stocks')
    stocks.value = data
  } catch (e) {
    ElMessage.error('加载股票列表失败')
  }
}

function selectStock(row) {
  selectedStock.value = row
  loadChart()
}

async function syncStock(code) {
  try {
    ElMessage.info(`正在同步 ${code} 数据...`)
    const { data } = await axios.post(`/api/stocks/${code}/sync?days=120`)
    ElMessage.success(`同步完成：${data.syncedRecords} 条 (日${data.daily}/周${data.weekly}/月${data.monthly})`)
    if (!selectedStock.value || selectedStock.value.code !== code) {
      const row = stocks.value.find(s => s.code === code)
      if (row) selectedStock.value = row
    }
    if (selectedStock.value && selectedStock.value.code === code) {
      loadChart()
    }
  } catch (e) {
    ElMessage.error('同步失败')
  }
}

async function loadChart() {
  if (!selectedStock.value) return
  try {
    const days = period.value === 'daily' ? 120 : period.value === 'weekly' ? 52 : 24
    const { data } = await axios.get(`/api/kline/${selectedStock.value.code}?days=${days}&period=${period.value}`)
    if (data.dates && data.dates.length > 0) {
      buildChart(data)
    } else {
      chartOption.value = null
    }
  } catch (e) {
    chartOption.value = null
  }
}

function buildChart(data) {
  const { dates, ohlc, volumes } = data
  const periodLabel = { daily: '日K', weekly: '周K', monthly: '月K' }[period.value] || 'K线'
  const last = ohlc.length ? ohlc[ohlc.length - 1] : null
  chartAria.value = `${selectedStock.value?.name || ''} ${periodLabel}，共${dates.length}个交易日` +
    (last ? `，最新收盘 ${last[1]}` : '')
  const ma5 = calcMA(ohlc, 5)
  const ma10 = calcMA(ohlc, 10)
  const ma20 = calcMA(ohlc, 20)
  const ma60 = calcMA(ohlc, 60)

  chartOption.value = {
    animation: false,
    tooltip: {
      trigger: 'axis',
      axisPointer: {
        type: 'cross',
        crossStyle: { color: '#667085', width: 0.5 },
        lineStyle: { color: '#d0d5dd', width: 0.5, type: 'dashed' }
      },
      padding: [8, 12],
      formatter: (params) => {
        if (!params || params.length === 0) return ''
        let html = `<div style="margin-bottom:4px;font-weight:600">${params[0].axisValue}</div>`
        for (const p of params) {
          if (p.seriesType === 'candlestick') {
            const d = p.data
            const color = d[1] >= d[0] ? CHART_UP : CHART_DOWN
            html += `<div style="color:${color}">开盘 ${d[0]} 收盘 ${d[1]}</div>`
            html += `<div style="color:${color}">最高 ${d[3]} 最低 ${d[2]}</div>`
          } else if (p.seriesName !== '成交量' && p.value !== '-') {
            html += `<div>${p.marker} ${p.seriesName}: ${p.value}</div>`
          }
        }
        return html
      }
    },
    legend: {
      data: ['K线', 'MA5', 'MA10', 'MA20', 'MA60'],
      top: 4,
      right: 20,
      itemWidth: 14, itemHeight: 8, itemGap: 16
    },
    grid: [
      { left: 56, right: 16, top: 36, height: '54%' },
      { left: 56, right: 16, top: '74%', height: '16%' }
    ],
    xAxis: [
      {
        type: 'category', data: dates, gridIndex: 0,
        axisLabel: {
          formatter: (val) => val.length > 8 ? val.slice(5) : val
        },
        splitLine: { show: false },
        boundaryGap: true
      },
      {
        type: 'category', data: dates, gridIndex: 1,
        axisLabel: { show: false },
        boundaryGap: true
      }
    ],
    yAxis: [
      { scale: true, gridIndex: 0 },
      { scale: true, gridIndex: 1, splitLine: { show: false }, axisLabel: { show: false } }
    ],
    dataZoom: [
      {
        type: 'inside', xAxisIndex: [0, 1], start: 0, end: 100,
        borderColor: 'transparent',
        backgroundColor: 'rgba(59,130,246,0.03)',
        fillerColor: 'rgba(59,130,246,0.06)'
      },
      {
        type: 'slider', xAxisIndex: [0, 1], start: 0, end: 100,
        top: '95%', height: 18,
        borderColor: '#e5e7eb',
        backgroundColor: '#fafafa',
        fillerColor: 'rgba(59,130,246,0.08)',
        handleStyle: { color: '#ffffff', borderColor: CHART_ACCENT, borderWidth: 1 },
        textStyle: { fontSize: 12 },
        dataBackground: { lineStyle: { color: '#d0d5dd' }, areaStyle: { color: '#f5f6f8' } }
      }
    ],
    series: [
      {
        name: 'K线', type: 'candlestick', data: ohlc, xAxisIndex: 0, yAxisIndex: 0,
        itemStyle: {
          color: CHART_UP, color0: CHART_DOWN,
          borderColor: CHART_UP, borderColor0: CHART_DOWN,
          borderWidth: 1
        },
        barWidth: '60%'
      },
      {
        name: 'MA5', type: 'line', data: ma5,
        smooth: true, lineStyle: { width: 1.2, color: '#d97706' },
        itemStyle: { color: '#d97706' },
        symbol: 'none', xAxisIndex: 0, yAxisIndex: 0
      },
      {
        name: 'MA10', type: 'line', data: ma10,
        smooth: true, lineStyle: { width: 1.2, color: CHART_ACCENT },
        itemStyle: { color: CHART_ACCENT },
        symbol: 'none', xAxisIndex: 0, yAxisIndex: 0
      },
      {
        name: 'MA20', type: 'line', data: ma20,
        smooth: true, lineStyle: { width: 1.2, color: '#7c5cfc' },
        itemStyle: { color: '#7c5cfc' },
        symbol: 'none', xAxisIndex: 0, yAxisIndex: 0
      },
      {
        name: 'MA60', type: 'line', data: ma60,
        smooth: true, lineStyle: { width: 1.2, color: '#db2777' },
        itemStyle: { color: '#db2777' },
        symbol: 'none', xAxisIndex: 0, yAxisIndex: 0
      },
      {
        name: '成交量', type: 'bar', data: volumes, xAxisIndex: 1, yAxisIndex: 1,
        barWidth: '60%',
        itemStyle: {
          color: (params) => {
            const idx = params.dataIndex
            return ohlc[idx][1] >= ohlc[idx][0] ? 'rgba(217,45,32,0.5)' : 'rgba(8,127,91,0.5)'
          },
          borderRadius: [1, 1, 0, 0]
        }
      }
    ]
  }
}

function calcMA(ohlc, period) {
  const result = []
  for (let i = 0; i < ohlc.length; i++) {
    if (i < period - 1) { result.push('-'); continue }
    let sum = 0
    for (let j = 0; j < period; j++) sum += ohlc[i - j][1]
    result.push((sum / period).toFixed(2))
  }
  return result
}

onMounted(() => {
  loadStocks()
  loadSentiment()
  loadClsTelegraph()
})
</script>

<style scoped>
.market-data { display: flex; flex-direction: column; gap: 20px; }

/* ===== 股票列表 + K线 ===== */
.kline-section { display: flex; min-height: 480px; }

.stock-sidebar {
  width: 220px; flex-shrink: 0;
  border-right: 1px solid var(--line);
  display: flex; flex-direction: column;
}
.sidebar-header {
  display: flex; align-items: center; justify-content: space-between;
  padding: 0 16px 10px;
}
.stock-list { flex: 1; overflow-y: auto; padding: 4px 8px 8px; }
.stock-item {
  display: flex; align-items: center; justify-content: space-between;
  padding: 10px 12px; border-radius: 8px; cursor: pointer;
  transition: background 0.15s;
  margin-bottom: 2px;
}
.stock-item:hover { background: var(--surface-2); }
.stock-item:focus-visible { outline: 2px solid var(--accent); outline-offset: -2px; }
.stock-item.active { background: var(--accent-soft); }
.stock-item.active .stock-name { color: var(--accent-text); }
.stock-info { display: flex; flex-direction: column; gap: 2px; }
.stock-name { font-size: 14px; font-weight: 500; color: var(--text); }
.stock-code { font-size: 12px; color: var(--text-3); }
.sync-btn { opacity: 0; transition: opacity 0.15s; }
.stock-item:hover .sync-btn, .stock-item:focus-within .sync-btn, .sync-btn:focus-visible { opacity: 1; }

.chart-area { flex: 1; min-width: 0; display: flex; flex-direction: column; }
.chart-header {
  display: flex; align-items: center; justify-content: space-between;
  padding: 0 20px 10px;
}
.chart-title { font-size: 14px; font-weight: 600; color: var(--text); }
.chart-code { font-size: 13px; font-weight: 400; color: var(--text-3); margin-left: 6px; }
.chart-container { flex: 1; min-height: 420px; }
.chart { width: 100%; height: 100%; }

/* ===== 情绪 / 快讯 ===== */
.info-row { display: grid; grid-template-columns: 1fr 1fr; gap: 32px; padding-top: 4px; }
.info-col { min-width: 0; }
.info-col + .info-col { border-left: 1px solid var(--line); padding-left: 32px; }

.sentiment-content { padding: 4px 0; }
.sentiment-date { font-size: 12px; color: var(--text-3); margin-bottom: 12px; }
.sentiment-stats { display: flex; gap: 24px; margin-bottom: 16px; }
.stat-item { display: flex; flex-direction: column; align-items: center; gap: 4px; }
.stat-label { font-size: 12px; color: var(--text-3); }
.stat-value { font-size: 22px; font-weight: 700; }
.stat-item.up .stat-value { color: var(--up); }
.stat-item.down .stat-value { color: var(--down); }
.stat-item.flat .stat-value { color: var(--text-3); }
.sentiment-level { display: flex; align-items: center; gap: 12px; margin-bottom: 8px; }
.ratio-text { font-size: 13px; color: var(--text-2); }
.sentiment-warning { font-size: 13px; padding: 4px 10px; border-radius: 6px; margin-top: 6px; display: inline-block; }
.sentiment-warning.panic { background: rgba(217, 45, 32, 0.08); color: var(--danger); }
.sentiment-warning.euphoric { background: rgba(217, 119, 6, 0.1); color: var(--warning); }
.sentiment-trend { margin-top: 12px; border-top: 1px solid var(--line); padding-top: 10px; }
.trend-title { font-size: 12px; color: var(--text-3); margin-bottom: 6px; font-weight: 500; }
.sentiment-chart { width: 100%; height: 160px; }

.cls-list { max-height: 320px; overflow-y: auto; }
.cls-item { padding: 9px 0; border-bottom: 1px solid var(--line); font-size: 13px; line-height: 1.6; display: flex; align-items: baseline; }
.cls-item:last-child { border-bottom: none; }
.cls-item.important { border-left: 3px solid var(--warning); padding-left: 10px; background: rgba(217, 119, 6, 0.04); }
.cls-badge {
  display: inline-block; font-size: 12px; color: var(--warning);
  background: var(--warning-soft-bg);
  padding: 1px 6px; border-radius: 3px; margin-right: 6px; font-weight: 600;
}
.cls-time { font-size: 12px; color: var(--text-3); margin-right: 8px; white-space: nowrap; }
.cls-content { color: var(--text-2); }
.cls-loading { text-align: center; color: var(--text-3); font-size: 13px; padding: 16px; }

/* ===== 响应式 ===== */
@media (max-width: 1024px) {
  .info-row { grid-template-columns: 1fr; gap: 20px; }
  .info-col + .info-col { border-left: none; padding-left: 0; border-top: 1px solid var(--line); padding-top: 20px; }
}
@media (max-width: 768px) {
  .kline-section { flex-direction: column; }
  .stock-sidebar { width: 100%; border-right: none; border-bottom: 1px solid var(--line); }
  .stock-list { max-height: 160px; }
  .chart-container { min-height: 320px; }
}
</style>
