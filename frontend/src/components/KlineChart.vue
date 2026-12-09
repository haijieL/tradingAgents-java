<template>
  <div class="kline-chart" role="img" :aria-label="chartAria">
    <v-chart :option="chartOption" autoresize theme="app-light" class="chart" />
  </div>
</template>

<script setup>
import { ref, watch, onMounted } from 'vue'
import { use } from 'echarts/core'
import { CanvasRenderer } from 'echarts/renderers'
import { CandlestickChart, BarChart, LineChart } from 'echarts/charts'
import {
  TitleComponent, TooltipComponent, GridComponent,
  DataZoomComponent, LegendComponent
} from 'echarts/components'
import VChart from 'vue-echarts'
import axios from 'axios'
import { registerAppTheme, CHART_UP, CHART_DOWN, CHART_ACCENT } from '../utils/chartTheme'

registerAppTheme()

use([
  CanvasRenderer, CandlestickChart, BarChart, LineChart,
  TitleComponent, TooltipComponent, GridComponent,
  DataZoomComponent, LegendComponent
])

const props = defineProps({
  stockCode: { type: String, required: true },
  days: { type: Number, default: 60 }
})

const chartOption = ref({})
const chartAria = ref('')

async function loadKline() {
  if (!props.stockCode) return
  try {
    const { data } = await axios.get(`/api/kline/${props.stockCode}?days=${props.days}`)
    buildChart(data)
  } catch (e) {
    console.error('Failed to load kline', e)
  }
}

function buildChart(data) {
  const { dates, ohlc, volumes } = data
  const lastClose = ohlc.length ? ohlc[ohlc.length - 1][1] : null
  const prevClose = ohlc.length > 1 ? ohlc[ohlc.length - 2][1] : null
  const changeText =
    lastClose != null && prevClose ? `，最新收盘 ${lastClose}，较前一日 ${(lastClose - prevClose >= 0 ? '+' : '') + ((lastClose - prevClose) / prevClose * 100).toFixed(2)}%` : ''
  chartAria.value = `${props.stockCode} 日K线，近${props.days}个交易日${changeText}`

  // 计算MA
  const ma5 = calcMA(ohlc, 5)
  const ma10 = calcMA(ohlc, 10)
  const ma20 = calcMA(ohlc, 20)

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
      data: ['K线', 'MA5', 'MA10', 'MA20'],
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
        type: 'inside', xAxisIndex: [0, 1], start: 50, end: 100,
        borderColor: 'transparent',
        backgroundColor: 'rgba(59,130,246,0.03)',
        fillerColor: 'rgba(59,130,246,0.06)'
      },
      {
        type: 'slider', xAxisIndex: [0, 1], start: 50, end: 100,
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
    for (let j = 0; j < period; j++) sum += ohlc[i - j][1] // close
    result.push((sum / period).toFixed(2))
  }
  return result
}

onMounted(loadKline)
watch(() => props.stockCode, loadKline)
</script>

<style scoped>
.kline-chart { width: 100%; height: 440px; }
.chart { width: 100%; height: 100%; }
</style>
