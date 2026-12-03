<template>
  <div class="kline-chart">
    <v-chart :option="chartOption" autoresize class="chart" />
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

  // 计算MA
  const ma5 = calcMA(ohlc, 5)
  const ma10 = calcMA(ohlc, 10)
  const ma20 = calcMA(ohlc, 20)

  chartOption.value = {
    animation: false,
    backgroundColor: 'transparent',
    tooltip: {
      trigger: 'axis',
      axisPointer: {
        type: 'cross',
        crossStyle: { color: '#909399', width: 0.5 },
        lineStyle: { color: '#c0c4cc', width: 0.5, type: 'dashed' }
      },
      backgroundColor: 'rgba(255,255,255,0.96)',
      borderColor: '#e4e7ed',
      borderWidth: 1,
      padding: [8, 12],
      textStyle: { fontSize: 12, color: '#303133' },
      extraCssText: 'border-radius: 8px; box-shadow: 0 2px 12px rgba(0,0,0,0.08);'
    },
    legend: {
      data: ['K线', 'MA5', 'MA10', 'MA20'],
      top: 4,
      right: 20,
      textStyle: { fontSize: 11, color: '#909399' },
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
          fontSize: 10, color: '#909399',
          formatter: (val) => val.length > 8 ? val.slice(5) : val
        },
        axisLine: { lineStyle: { color: '#e4e7ed' } },
        axisTick: { show: false },
        splitLine: { show: false },
        boundaryGap: true
      },
      {
        type: 'category', data: dates, gridIndex: 1,
        axisLabel: { show: false },
        axisLine: { lineStyle: { color: '#e4e7ed' } },
        axisTick: { show: false },
        boundaryGap: true
      }
    ],
    yAxis: [
      {
        scale: true, gridIndex: 0,
        splitLine: { lineStyle: { color: '#f5f5f5', type: 'dashed' } },
        axisLabel: { fontSize: 10, color: '#909399' },
        axisLine: { show: false },
        axisTick: { show: false }
      },
      {
        scale: true, gridIndex: 1,
        splitLine: { show: false },
        axisLabel: { show: false },
        axisLine: { show: false },
        axisTick: { show: false }
      }
    ],
    dataZoom: [
      {
        type: 'inside', xAxisIndex: [0, 1], start: 50, end: 100,
        borderColor: 'transparent',
        backgroundColor: 'rgba(64,158,255,0.05)',
        fillerColor: 'rgba(64,158,255,0.08)',
        handleStyle: { color: '#409eff', borderColor: '#409eff' }
      },
      {
        type: 'slider', xAxisIndex: [0, 1], start: 50, end: 100,
        top: '95%', height: 18,
        borderColor: '#e4e7ed',
        backgroundColor: '#fafafa',
        fillerColor: 'rgba(64,158,255,0.1)',
        handleStyle: { color: '#fff', borderColor: '#409eff', borderWidth: 1 },
        textStyle: { fontSize: 10, color: '#909399' },
        dataBackground: { lineStyle: { color: '#dcdfe6' }, areaStyle: { color: '#f5f7fa' } }
      }
    ],
    series: [
      {
        name: 'K线', type: 'candlestick', data: ohlc, xAxisIndex: 0, yAxisIndex: 0,
        itemStyle: {
          color: '#ef5350', color0: '#26a69a',
          borderColor: '#ef5350', borderColor0: '#26a69a',
          borderWidth: 1
        },
        barWidth: '60%'
      },
      {
        name: 'MA5', type: 'line', data: ma5,
        smooth: true, lineStyle: { width: 1.2, color: '#f5a623' },
        itemStyle: { color: '#f5a623' },
        symbol: 'none', xAxisIndex: 0, yAxisIndex: 0
      },
      {
        name: 'MA10', type: 'line', data: ma10,
        smooth: true, lineStyle: { width: 1.2, color: '#409eff' },
        itemStyle: { color: '#409eff' },
        symbol: 'none', xAxisIndex: 0, yAxisIndex: 0
      },
      {
        name: 'MA20', type: 'line', data: ma20,
        smooth: true, lineStyle: { width: 1.2, color: '#9b59b6' },
        itemStyle: { color: '#9b59b6' },
        symbol: 'none', xAxisIndex: 0, yAxisIndex: 0
      },
      {
        name: '成交量', type: 'bar', data: volumes, xAxisIndex: 1, yAxisIndex: 1,
        barWidth: '60%',
        itemStyle: {
          color: (params) => {
            const idx = params.dataIndex
            return ohlc[idx][1] >= ohlc[idx][0] ? 'rgba(239,83,80,0.6)' : 'rgba(38,166,154,0.6)'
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
