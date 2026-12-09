<template>
  <div class="reports-view">
    <!-- 列表视图 -->
    <div v-if="!currentReport">
      <div class="section-head">
        <h3 class="section-title">历史分析报告</h3>
        <el-button size="default" @click="loadReports" :loading="loading">刷新</el-button>
      </div>

      <el-table :data="reports" stripe v-loading="loading" empty-text="暂无分析报告，完成一次智能分析后将自动保存">
        <el-table-column prop="stockCode" label="代码" width="80" />
        <el-table-column prop="stockName" label="名称" width="100" />
        <el-table-column label="状态" width="80">
          <template #default="{ row }">
            <el-tag v-if="row.status === 'COMPLETED'" type="success" size="default">完成</el-tag>
            <el-tag v-else-if="row.status === 'FAILED'" type="danger" size="default">失败</el-tag>
            <el-tag v-else-if="row.status === 'RUNNING'" type="warning" size="default">运行中</el-tag>
            <el-tag v-else size="default">{{ row.status || '-' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="最终决策" min-width="200">
          <template #default="{ row }">
            <div class="decision-preview">{{ extractDecision(row.finalDecision || row.researchDecision) }}</div>
          </template>
        </el-table-column>
        <el-table-column label="耗时" width="90">
          <template #default="{ row }">{{ row.durationMs ? (row.durationMs / 1000).toFixed(1) + 's' : '-' }}</template>
        </el-table-column>
        <el-table-column label="时间" width="160">
          <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="170">
          <template #default="{ row }">
            <el-button size="default" type="primary" text @click="viewDetail(row)">详情</el-button>
            <el-button v-if="row.status === 'FAILED'" size="default" type="warning" text @click="resumeAnalysis(row)">继续</el-button>
            <el-button size="default" type="danger" text @click="deleteReport(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- 详情整页视图 -->
    <div v-else class="report-detail">
      <div class="detail-toolbar">
        <el-button link type="primary" @click="backToList">
          <el-icon style="margin-right: 4px"><ArrowLeft /></el-icon>返回列表
        </el-button>
      </div>
      <div class="detail-title">
        {{ currentReport.stockName || currentReport.stockCode }}
        <span class="detail-code">{{ currentReport.stockCode }}</span>
        <el-tag v-if="currentReport.status === 'COMPLETED'" type="success" size="small">完成</el-tag>
        <el-tag v-else-if="currentReport.status === 'FAILED'" type="danger" size="small">失败</el-tag>
        <el-tag v-else type="warning" size="small">{{ currentReport.status || '-' }}</el-tag>
      </div>
      <div class="detail-meta">
        分析时间 {{ formatTime(currentReport.createdAt) }}
        <template v-if="currentReport.durationMs"> · 耗时 {{ (currentReport.durationMs / 1000).toFixed(1) }}s</template>
        <template v-if="currentReport.totalTokens"> · {{ currentReport.totalTokens }} tokens</template>
      </div>

      <el-tabs v-model="detailTab" class="report-tabs">
        <el-tab-pane label="最终决策" name="final">
          <div class="markdown-body" v-html="renderMd(currentReport.finalDecision)"></div>
        </el-tab-pane>
        <el-tab-pane label="技术面" name="market">
          <div class="markdown-body" v-html="renderMd(currentReport.marketReport)"></div>
        </el-tab-pane>
        <el-tab-pane label="消息面" name="news">
          <div class="markdown-body" v-html="renderMd(currentReport.newsReport)"></div>
        </el-tab-pane>
        <el-tab-pane label="情绪面" name="social">
          <div class="markdown-body" v-html="renderMd(currentReport.socialReport)"></div>
        </el-tab-pane>
        <el-tab-pane label="基本面" name="fundamental">
          <div class="markdown-body" v-html="renderMd(currentReport.fundamentalReport)"></div>
        </el-tab-pane>
        <el-tab-pane label="投资决策" name="invest">
          <div class="markdown-body" v-html="renderMd(currentReport.researchDecision)"></div>
        </el-tab-pane>
        <el-tab-pane label="交易计划" name="trade">
          <div class="markdown-body" v-html="renderMd(currentReport.tradeDecision)"></div>
        </el-tab-pane>
        <el-tab-pane v-if="currentReport.bullArguments" label="多空辩论(旧)" name="bull">
          <div class="markdown-body" v-html="renderMd(currentReport.bullArguments)"></div>
        </el-tab-pane>
        <el-tab-pane v-if="currentReport.riskDebate" label="风控辩论(旧)" name="riskDebate">
          <div class="markdown-body" v-html="renderMd(currentReport.riskDebate)"></div>
        </el-tab-pane>
        <el-tab-pane label="经验记忆" name="memory">
          <div class="markdown-body" v-html="renderMd(currentReport.recalledMemories)"></div>
        </el-tab-pane>
      </el-tabs>

      <!-- 反思评估 -->
      <div class="reflect-section">
        <el-button type="warning" plain size="default" @click="showReflect = true">
          反思评估这次决策
        </el-button>
      </div>
    </div>

    <!-- 反思弹窗 -->
    <el-dialog v-model="showReflect" title="反思评估" width="500px">
      <el-form label-position="top">
        <el-form-item label="决策结果">
          <el-radio-group v-model="reflectForm.outcome">
            <el-radio value="正确">正确</el-radio>
            <el-radio value="错误">错误</el-radio>
            <el-radio value="部分正确">部分正确</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="经验教训">
          <el-input v-model="reflectForm.lesson" type="textarea" :rows="4"
            placeholder="写下你的反思：为什么对了/错了？下次遇到类似情况应该注意什么？" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="showReflect = false">取消</el-button>
        <el-button type="primary" @click="submitReflect" :loading="reflectLoading">提交反思</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, onMounted, onActivated } from 'vue'
import { useRouter } from 'vue-router'
import { ArrowLeft } from '@element-plus/icons-vue'
import { marked } from 'marked'
import { ElMessage, ElMessageBox } from 'element-plus'
import axios from 'axios'

const router = useRouter()

const reports = ref([])
const loading = ref(false)
const currentReport = ref(null)
const detailTab = ref('final')

// 部分流水线不产出 finalDecision（决策词落在 researchDecision），默认页签落到有内容的节
function openDetail(row) {
  currentReport.value = row
  detailTab.value = row.finalDecision ? 'final' : 'invest'
}

async function loadReports() {
  loading.value = true
  try {
    const { data } = await axios.get('/api/reports')
    reports.value = data
  } catch (e) {
    console.error('Failed to load reports', e)
    reports.value = []
  } finally {
    loading.value = false
  }
}

function viewDetail(row) {
  openDetail(row)
}

function backToList() {
  currentReport.value = null
}

function resumeAnalysis(row) {
  router.push({ path: '/', query: { resume: row.id, stock: row.stockCode } })
}

async function deleteReport(row) {
  try {
    await ElMessageBox.confirm(
      `确定删除 ${row.stockName || row.stockCode} 的分析报告吗？删除后不可恢复。`,
      '删除确认',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
    await axios.delete(`/api/reports/${row.id}`)
    ElMessage.success('已删除')
    loadReports()
  } catch (e) {
    if (e !== 'cancel') {
      ElMessage.error('删除失败: ' + (e.response?.data?.message || e.message))
    }
  }
}

function extractDecision(text) {
  if (!text) return '暂无'
  const plain = text.replace(/[#*\-\n]/g, ' ').trim()
  return plain.substring(0, 80) + (plain.length > 80 ? '...' : '')
}

function renderMd(text) {
  if (!text) return '<p class="no-data">暂无数据</p>'
  return marked(text)
}

function formatTime(ts) {
  if (!ts) return ''
  return new Date(ts).toLocaleString('zh-CN')
}

// ===== 反思评估 =====
const showReflect = ref(false)
const reflectLoading = ref(false)
const reflectForm = ref({ outcome: '', lesson: '' })

async function submitReflect() {
  if (!currentReport.value) return
  if (!reflectForm.value.outcome) {
    ElMessage.warning('请先选择决策结果')
    return
  }
  reflectLoading.value = true
  try {
    await axios.post(`/api/reports/${currentReport.value.id}/reflect`, {
      outcome: reflectForm.value.outcome,
      lesson: reflectForm.value.lesson
    })
    ElMessage.success('反思已保存，下次分析将召回此经验')
    showReflect.value = false
    reflectForm.value = { outcome: '', lesson: '' }
  } catch (e) {
    ElMessage.error('提交失败: ' + (e.response?.data?.message || e.message))
  } finally {
    reflectLoading.value = false
  }
}

onMounted(loadReports)
onActivated(loadReports)
</script>

<style scoped>
.decision-preview { font-size: 13px; color: var(--text-2); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

/* 详情整页 */
.detail-toolbar { margin-bottom: 10px; }
.detail-title { font-size: 20px; font-weight: 700; color: var(--text); display: flex; align-items: center; gap: 10px; }
.detail-code { font-size: 14px; font-weight: 400; color: var(--text-3); }
.detail-meta { font-size: 13px; color: var(--text-3); margin: 6px 0 4px; }
.report-tabs { margin-top: 12px; }
.report-tabs :deep(.el-tabs__content) { max-width: 860px; }
.markdown-body { line-height: 1.75; }
.reflect-section { margin-top: 20px; padding-top: 14px; border-top: 1px solid var(--line); }
</style>
