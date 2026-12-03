<template>
  <div class="paper-trading">
    <!-- 账户总览 -->
    <el-row :gutter="16" class="summary-row">
      <el-col :span="6">
        <el-card shadow="hover" class="stat-card">
          <div class="stat-label">总资产</div>
          <div class="stat-value">{{ formatMoney(summary.totalAssets) }}</div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover" class="stat-card">
          <div class="stat-label">可用资金</div>
          <div class="stat-value">{{ formatMoney(summary.available) }}</div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover" class="stat-card">
          <div class="stat-label">持仓市值</div>
          <div class="stat-value">{{ formatMoney(summary.totalMarketValue) }}</div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover" class="stat-card">
          <div class="stat-label">总盈亏</div>
          <div class="stat-value" :class="pnlClass(summary.totalPnl)">
            {{ formatMoney(summary.totalPnl) }} ({{ summary.totalPnlRatio }}%)
          </div>
        </el-card>
      </el-col>
    </el-row>

    <el-row :gutter="16">
      <!-- 持仓列表 -->
      <el-col :span="14">
        <el-card shadow="hover">
          <template #header><span>当前持仓</span></template>
          <el-table :data="summary.positions" stripe size="default" empty-text="暂无持仓">
            <el-table-column prop="stockCode" label="代码" width="80" />
            <el-table-column prop="quantity" label="持仓量" width="80" />
            <el-table-column prop="avgCost" label="成本价" width="90" />
            <el-table-column prop="currentPrice" label="现价" width="90" />
            <el-table-column label="盈亏" width="120">
              <template #default="{ row }">
                <span :class="pnlClass(row.unrealizedPnl)">
                  {{ formatMoney(row.unrealizedPnl) }}
                </span>
              </template>
            </el-table-column>
            <el-table-column label="盈亏比" width="90">
              <template #default="{ row }">
                <span :class="pnlClass(row.pnlRatio)">{{ row.pnlRatio }}%</span>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="80">
              <template #default="{ row }">
                <el-button size="default" type="danger" text @click="openSell(row)">卖出</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-card>
      </el-col>

      <!-- 交易面板 -->
      <el-col :span="10">
        <el-card shadow="hover">
          <template #header><span>快速交易</span></template>
          <el-form :model="tradeForm" label-width="70px" size="default">
            <el-form-item label="股票代码">
              <el-input v-model="tradeForm.stockCode" placeholder="600519" />
            </el-form-item>
            <el-form-item label="方向">
              <el-radio-group v-model="tradeForm.direction">
                <el-radio-button value="BUY">买入</el-radio-button>
                <el-radio-button value="SELL">卖出</el-radio-button>
              </el-radio-group>
            </el-form-item>
            <el-form-item label="价格">
              <el-input-number v-model="tradeForm.price" :precision="2" :step="0.01" :min="0.01" style="width:100%" :loading="priceLoading" />
            </el-form-item>
            <el-form-item label="数量">
              <el-input-number v-model="tradeForm.quantity" :step="100" :min="100" style="width:100%" />
            </el-form-item>
            <el-form-item>
              <el-button
                :type="tradeForm.direction === 'BUY' ? 'danger' : 'success'"
                style="width:100%"
                @click="executeTrade"
                :loading="trading"
              >
                {{ tradeForm.direction === 'BUY' ? '买入' : '卖出' }}
              </el-button>
            </el-form-item>
          </el-form>
        </el-card>

        <!-- 最近交易 -->
        <el-card shadow="hover" style="margin-top:16px">
          <template #header><span>最近交易</span></template>
          <el-table :data="orders.slice(0, 8)" stripe size="default" empty-text="暂无交易">
            <el-table-column prop="stockCode" label="代码" width="70" />
            <el-table-column label="方向" width="60">
              <template #default="{ row }">
                <el-tag :type="row.direction === 'BUY' ? 'danger' : 'success'" size="default">
                  {{ row.direction === 'BUY' ? '买' : '卖' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="price" label="价格" width="80" />
            <el-table-column prop="quantity" label="数量" width="70" />
            <el-table-column label="时间">
              <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
            </el-table-column>
          </el-table>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted, watch } from 'vue'
import { ElMessage } from 'element-plus'
import axios from 'axios'

const ACCOUNT_ID = 1

const summary = ref({
  totalAssets: 0, available: 0, totalMarketValue: 0,
  totalPnl: 0, totalPnlRatio: 0, positions: []
})
const orders = ref([])
const trading = ref(false)
const priceLoading = ref(false)

const tradeForm = reactive({
  stockCode: '',
  direction: 'BUY',
  price: 0,
  quantity: 100
})

// 输入股票代码后自动获取最新价格
let priceTimer = null
watch(() => tradeForm.stockCode, (code) => {
  clearTimeout(priceTimer)
  if (!code || code.length !== 6) {
    tradeForm.price = 0
    return
  }
  priceTimer = setTimeout(async () => {
    priceLoading.value = true
    try {
      const { data } = await axios.get(`/api/trading/price/${code}`)
      if (data.price != null) {
        tradeForm.price = Number(data.price)
      }
    } catch (e) {
      // 静默失败，不干扰用户输入
    } finally {
      priceLoading.value = false
    }
  }, 600)
})

async function loadAccount() {
  try {
    const { data } = await axios.get(`/api/trading/account/${ACCOUNT_ID}`)
    summary.value = data
  } catch (e) { console.error(e) }
}

async function loadOrders() {
  try {
    const { data } = await axios.get(`/api/trading/orders/${ACCOUNT_ID}`)
    orders.value = data
  } catch (e) { console.error(e) }
}

async function executeTrade() {
  if (!tradeForm.stockCode || tradeForm.price <= 0) {
    ElMessage.warning('请填写完整的交易信息')
    return
  }
  trading.value = true
  try {
    const url = tradeForm.direction === 'BUY' ? '/api/trading/buy' : '/api/trading/sell'
    await axios.post(url, {
      accountId: ACCOUNT_ID,
      stockCode: tradeForm.stockCode,
      direction: tradeForm.direction,
      price: tradeForm.price,
      quantity: tradeForm.quantity
    })
    ElMessage.success(`${tradeForm.direction === 'BUY' ? '买入' : '卖出'}成功`)
    await Promise.all([loadAccount(), loadOrders()])
  } catch (e) {
    ElMessage.error(e.response?.data?.error || '交易失败')
  } finally {
    trading.value = false
  }
}

function openSell(row) {
  tradeForm.stockCode = row.stockCode
  tradeForm.direction = 'SELL'
  tradeForm.price = row.currentPrice
  tradeForm.quantity = row.quantity
}

function formatMoney(val) {
  if (val == null) return '0.00'
  return Number(val).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

function pnlClass(val) {
  if (val > 0) return 'text-red'
  if (val < 0) return 'text-green'
  return ''
}

function formatTime(ts) {
  if (!ts) return ''
  return new Date(ts).toLocaleString('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' })
}

onMounted(() => { loadAccount(); loadOrders() })
</script>

<style scoped>
.summary-row { margin-bottom: 16px; }
.stat-card { text-align: center; border-radius: 10px; }
.stat-card :deep(.el-card__body) { padding: 18px 16px; }
.stat-label { font-size: 13px; color: #71717a; margin-bottom: 6px; font-weight: 500; }
.stat-value { font-size: 22px; font-weight: 700; color: #f5f6f7; }
.text-red { color: #f87171; }
.text-green { color: #34d399; }

:deep(.el-card) { border-radius: 10px; }
:deep(.el-card__header) { font-weight: 600; font-size: 14px; color: #f5f6f7; }

@media (max-width: 768px) {
  .summary-row :deep(.el-col) { margin-bottom: 12px; }
  .stat-value { font-size: 18px; }
}
</style>
