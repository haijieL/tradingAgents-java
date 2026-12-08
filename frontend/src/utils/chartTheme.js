import { registerTheme } from 'echarts/core'

export const CHART_UP = '#f04438'
export const CHART_DOWN = '#12b76a'
export const CHART_ACCENT = '#3b82f6'

let registered = false

// 统一浅色图表主题：轴线/分隔线/轴文字/tooltip 全局一致，
// 系列与K线红绿由各 option 自行指定
export function registerAppTheme() {
  if (registered) return
  registered = true
  registerTheme('app-light', {
    color: [CHART_ACCENT, '#d97706', '#7c5cfc', '#db2777', CHART_DOWN],
    backgroundColor: 'transparent',
    legend: { textStyle: { color: '#86909c', fontSize: 11 } },
    categoryAxis: {
      axisLine: { lineStyle: { color: '#e5e7eb' } },
      axisTick: { show: false },
      axisLabel: { color: '#86909c', fontSize: 10 },
      splitLine: { show: false }
    },
    valueAxis: {
      axisLine: { show: false },
      axisTick: { show: false },
      axisLabel: { color: '#86909c', fontSize: 10 },
      splitLine: { lineStyle: { color: '#eceef1', type: 'dashed' } }
    },
    tooltip: {
      backgroundColor: '#ffffff',
      borderColor: '#e5e7eb',
      borderWidth: 1,
      textStyle: { color: '#1f2329', fontSize: 12 },
      extraCssText: 'border-radius:8px;box-shadow:0 4px 16px rgba(16,24,40,.08);'
    }
  })
}
