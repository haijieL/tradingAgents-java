<template>
  <div class="reports-view">
    <el-card shadow="hover">
      <template #header>
        <div class="card-header">
          <span>历史分析报告</span>
          <el-button size="default" @click="loadReports" :loading="loading">刷新</el-button>
        </div>
      </template>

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
            <div class="decision-preview">{{ extractDecision(row.finalDecision) }}</div>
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
    </el-card>

    <!-- 报告详情弹窗 -->
    <el-dialog v-model="showDetail" title="分析报告详情" width="80%" top="5vh">
      <div v-if="currentReport" class="report-detail">
        <el-descriptions :column="3" border size="default" class="report-meta">
          <el-descriptions-item label="股票代码">{{ currentReport.stockCode }}</el-descriptions-item>
          <el-descriptions-item label="股票名称">{{ currentReport.stockName }}</el-descriptions-item>
          <el-descriptions-item label="分析时间">{{ formatTime(currentReport.createdAt) }}</el-descriptions-item>
          <el-descriptions-item label="总耗时">{{ currentReport.durationMs ? (currentReport.durationMs / 1000).toFixed(1) + 's' : '-' }}</el-descriptions-item>
          <el-descriptions-item label="Token消耗">{{ currentReport.totalTokens }}</el-descriptions-item>
        </el-descriptions>

        <el-tabs class="report-tabs">
          <el-tab-pane label="最终决策">
            <div class="markdown-body" v-html="renderMd(currentReport.finalDecision)"></div>
          </el-tab-pane>
          <el-tab-pane label="技术面">
            <div class="markdown-body" v-html="renderMd(currentReport.marketReport)"></div>
          </el-tab-pane>
          <el-tab-pane label="消息面">
            <div class="markdown-body" v-html="renderMd(currentReport.newsReport)"></div>
          </el-tab-pane>
          <el-tab-pane label="情绪面">
            <div class="markdown-body" v-html="renderMd(currentReport.socialReport)"></div>
          </el-tab-pane>
          <el-tab-pane label="基本面">
            <div class="markdown-body" v-html="renderMd(currentReport.fundamentalReport)"></div>
          </el-tab-pane>
          <el-tab-pane label="投资决策">
            <div class="markdown-body" v-html="renderMd(currentReport.researchDecision)"></div>
          </el-tab-pane>
          <el-tab-pane label="交易计划">
            <div class="markdown-body" v-html="renderMd(currentReport.tradeDecision)"></div>
          </el-tab-pane>
          <el-tab-pane v-if="currentReport.bullArguments" label="多空辩论(旧)">
            <div class="markdown-body" v-html="renderMd(currentReport.bullArguments)"></div>
          </el-tab-pane>
          <el-tab-pane v-if="currentReport.riskDebate" label="风控辩论(旧)">
            <div class="markdown-body" v-html="renderMd(currentReport.riskDebate)"></div>
          </el-tab-pane>
          <el-tab-pane label="经验记忆">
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
    </el-dialog>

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
import { marked } from 'marked'
import { ElMessage, ElMessageBox } from 'element-plus'
import axios from 'axios'

const router = useRouter()

const reports = ref([])
const loading = ref(false)
const showDetail = ref(false)
const currentReport = ref(null)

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
  currentReport.value = row
  showDetail.value = true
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
  if (!text) return '<p style="color:#909399">暂无数据</p>'
  return marked(text)
}

function formatTime(ts) {
  if (!ts) return ''
  return new Date(ts).toLocaleString('zh-CN')
}

// ===== 反思评估 =====
const showReflect = ref(false)
const reflectLoading = ref(false)
const reflectForm = ref({ outcome: '正确', lesson: '' })

async function submitReflect() {
  if (!currentReport.value) return
  reflectLoading.value = true
  try {
    await axios.post(`/api/reports/${currentReport.value.id}/reflect`, {
      outcome: reflectForm.value.outcome,
      lesson: reflectForm.value.lesson
    })
    ElMessage.success('反思已保存，下次分析将召回此经验')
    showReflect.value = false
    reflectForm.value = { outcome: '正确', lesson: '' }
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
.reports-view :deep(.el-card) { border-radius: 10px; }
.card-header { display: flex; justify-content: space-between; align-items: center; font-weight: 600; font-size: 14px; color: #f5f6f7; }
.decision-preview { font-size: 13px; color: #a1a1aa; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.report-meta { margin-bottom: 16px; }
.report-tabs { margin-top: 12px; }
.markdown-body { font-size: 14px; line-height: 1.7; max-height: 500px; overflow-y: auto; padding: 8px; color: #c9cdd4; }
.markdown-body :deep(h1), .markdown-body :deep(h2), .markdown-body :deep(h3) { margin: 12px 0 8px; color: #f5f6f7; }
.markdown-body :deep(table) { border-collapse: collapse; width: 100%; }
.markdown-body :deep(th), .markdown-body :deep(td) { border: 1px solid rgba(255,255,255,0.10); padding: 6px 10px; font-size: 13px; }
.markdown-body :deep(th) { background: #16181d; font-weight: 600; color: #a1a1aa; }
.reflect-section { margin-top: 16px; padding-top: 12px; border-top: 1px solid rgba(255,255,255,0.08); }
</style>
