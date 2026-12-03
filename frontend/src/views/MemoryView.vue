<template>
  <div class="memory-view">
    <div class="memory-header">
      <h2 class="page-title">历史经验记忆</h2>
      <div class="header-actions">
        <el-input v-model="searchQuery" placeholder="语义搜索经验..." size="default" style="width: 240px"
                  @keyup.enter="doSearch" clearable />
        <el-button type="primary" size="default" @click="doSearch">搜索</el-button>
        <el-button size="default" @click="openAdd">手动添加</el-button>
        <el-button size="default" @click="loadMemories">刷新</el-button>
      </div>
    </div>

    <!-- 统计 -->
    <div class="stats-row" v-if="stats">
      <div class="stat-chip">总计 {{ stats.total }} 条</div>
      <div class="stat-chip">情境记忆 {{ stats.situations }}</div>
      <div class="stat-chip">反思教训 {{ stats.reflections }}</div>
    </div>

    <!-- 筛选 -->
    <div class="filter-row">
      <el-select v-model="filterStock" placeholder="按股票筛选" clearable size="default" style="width: 160px" @change="loadMemories">
        <el-option v-for="s in stockList" :key="s.code" :label="s.code" :value="s.code" />
      </el-select>
      <el-select v-model="filterType" placeholder="按类型筛选" clearable size="default" style="width: 160px" @change="loadMemories">
        <el-option label="情境记忆" value="situation_memory" />
        <el-option label="反思教训" value="reflection_memory" />
      </el-select>
      <el-button v-if="filterStock" type="danger" size="small" text @click="deleteByStock">
        清空 {{ filterStock }} 全部记忆
      </el-button>
    </div>

    <!-- 记忆列表 -->
    <div class="memory-list">
      <div v-for="m in memories" :key="m.id" class="memory-card">
        <div class="memory-meta">
          <el-tag size="small" :type="getTypeTag(m)" effect="plain">{{ getTypeLabel(m) }}</el-tag>
          <span class="memory-stock">{{ getStock(m) }}</span>
          <el-button size="small" text type="danger" @click="deleteMemory(m.id)">删除</el-button>
        </div>
        <div class="memory-content">{{ getContent(m) }}</div>
      </div>
      <el-empty v-if="memories.length === 0" description="暂无记忆数据" :image-size="60" />
    </div>

    <!-- 添加对话框 -->
    <el-dialog v-model="addDialog.visible" title="添加经验" width="560px" destroy-on-close>
      <el-form :model="addDialog.form" label-width="80px">
        <el-form-item label="股票代码">
          <el-input v-model="addDialog.form.stockCode" placeholder="如 300502，通用经验填 GENERAL" />
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="addDialog.form.type" style="width: 100%">
            <el-option label="反思教训" value="reflection_memory" />
            <el-option label="情境记忆" value="situation_memory" />
          </el-select>
        </el-form-item>
        <el-form-item label="内容">
          <el-input v-model="addDialog.form.content" type="textarea" :rows="6"
                    placeholder="写下经验教训，如：300502 在月线高位放量滞涨时不应抄底，需等日线底背驰确认..." />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="addDialog.visible = false">取消</el-button>
        <el-button type="primary" @click="saveMemory" :loading="addDialog.saving">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue'
import axios from 'axios'
import { ElMessage, ElMessageBox } from 'element-plus'

const memories = ref([])
const stats = ref(null)
const stockList = ref([])
const searchQuery = ref('')
const filterStock = ref('')
const filterType = ref('')

const addDialog = reactive({
  visible: false, saving: false,
  form: { stockCode: '', type: 'reflection_memory', content: '' }
})

function getContent(m) {
  return m.content || m.text || ''
}
function getStock(m) {
  const meta = m.metadata || m
  return meta.stock_code || ''
}
function getTypeLabel(m) {
  const meta = m.metadata || m
  const t = meta.type || ''
  return t === 'reflection_memory' ? '反思' : '情境'
}
function getTypeTag(m) {
  const meta = m.metadata || m
  return meta.type === 'reflection_memory' ? 'warning' : 'info'
}

async function loadMemories() {
  try {
    const params = { limit: 50 }
    if (filterStock.value) params.stockCode = filterStock.value
    if (filterType.value) params.type = filterType.value
    const { data } = await axios.get('/api/memories', { params })
    memories.value = data
  } catch (e) { ElMessage.error('加载失败') }
}

async function loadStats() {
  try {
    const { data } = await axios.get('/api/memories/stats')
    stats.value = data
    stockList.value = data.stocks || []
  } catch (e) { /* ignore */ }
}

async function doSearch() {
  if (!searchQuery.value.trim()) { loadMemories(); return }
  try {
    const { data } = await axios.get('/api/memories/search', { params: { query: searchQuery.value, topK: 20 } })
    memories.value = data
  } catch (e) { ElMessage.error('搜索失败') }
}

function openAdd() {
  addDialog.form = { stockCode: filterStock.value || '', type: 'reflection_memory', content: '' }
  addDialog.visible = true
}

async function saveMemory() {
  if (!addDialog.form.content.trim()) { ElMessage.warning('内容不能为空'); return }
  addDialog.saving = true
  try {
    await axios.post('/api/memories', addDialog.form)
    ElMessage.success('已添加')
    addDialog.visible = false
    await Promise.all([loadMemories(), loadStats()])
  } catch (e) { ElMessage.error('添加失败') } finally { addDialog.saving = false }
}

async function deleteMemory(id) {
  try {
    await ElMessageBox.confirm('确定删除这条记忆？', '确认', { type: 'warning' })
    await axios.delete(`/api/memories/${id}`)
    ElMessage.success('已删除')
    await Promise.all([loadMemories(), loadStats()])
  } catch (e) { if (e !== 'cancel') ElMessage.error('删除失败') }
}

async function deleteByStock() {
  try {
    await ElMessageBox.confirm(`确定清空 ${filterStock.value} 的全部记忆？不可恢复。`, '确认', { type: 'warning' })
    await axios.delete(`/api/memories/by-stock/${filterStock.value}`)
    ElMessage.success('已清空')
    filterStock.value = ''
    await Promise.all([loadMemories(), loadStats()])
  } catch (e) { if (e !== 'cancel') ElMessage.error('操作失败') }
}

onMounted(() => { loadMemories(); loadStats() })
</script>

<style scoped>
.memory-view { display: flex; flex-direction: column; gap: 16px; }
.memory-header { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 12px; }
.page-title { font-size: 18px; font-weight: 700; color: #f5f6f7; }
.header-actions { display: flex; gap: 8px; align-items: center; }
.stats-row { display: flex; gap: 12px; }
.stat-chip { font-size: 13px; color: #a1a1aa; background: #16181d; border: 1px solid rgba(255,255,255,0.10); padding: 4px 12px; border-radius: 6px; }
.filter-row { display: flex; gap: 12px; align-items: center; }
.memory-list { display: flex; flex-direction: column; gap: 10px; }
.memory-card { background: #14161a; border: 1px solid rgba(255,255,255,0.08); border-radius: 10px; padding: 14px 16px; }
.memory-card:hover { border-color: rgba(255,255,255,0.18); }
.memory-meta { display: flex; align-items: center; gap: 10px; margin-bottom: 8px; }
.memory-stock { font-size: 12px; color: #71717a; font-family: monospace; }
.memory-content { font-size: 13px; color: #c9cdd4; line-height: 1.6; white-space: pre-wrap; max-height: 120px; overflow-y: auto; }
</style>
