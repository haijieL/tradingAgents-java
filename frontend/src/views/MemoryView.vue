<template>
  <div class="memory-view">
    <!-- 工具行 -->
    <div class="toolbar-row">
      <el-input v-model="searchQuery" placeholder="语义搜索经验..." size="default" style="width: 240px"
                @keyup.enter="doSearch" clearable />
      <el-button type="primary" size="default" @click="doSearch">搜索</el-button>
      <el-select v-model="filterStock" placeholder="按股票筛选" clearable size="default" style="width: 150px" @change="loadMemories">
        <el-option v-for="s in stockList" :key="s.code" :label="s.code" :value="s.code" />
      </el-select>
      <el-select v-model="filterType" placeholder="按类型筛选" clearable size="default" style="width: 150px" @change="loadMemories">
        <el-option label="情境记忆" value="situation_memory" />
        <el-option label="反思教训" value="reflection_memory" />
      </el-select>
      <el-button v-if="filterStock" type="danger" size="default" text @click="deleteByStock">
        清空 {{ filterStock }} 全部记忆
      </el-button>
      <div class="toolbar-spacer"></div>
      <el-button size="default" @click="openAdd">手动添加</el-button>
    </div>

    <!-- 统计一行灰字 -->
    <div class="meta-line" v-if="stats">
      总计 {{ stats.total }} 条 · 情境记忆 {{ stats.situations }} 条 · 反思教训 {{ stats.reflections }} 条
    </div>

    <!-- 记忆行列表 -->
    <div class="memory-list">
      <div
        v-for="m in memories" :key="m.id"
        class="memory-row"
        role="button" tabindex="0"
        aria-label="查看记忆全文"
        @click="openDetail(m)"
        @keydown.enter="openDetail(m)"
        @keydown.space.prevent="openDetail(m)"
      >
        <el-tag size="small" :type="getTypeTag(m)" effect="plain" class="memory-tag">{{ getTypeLabel(m) }}</el-tag>
        <span class="memory-stock">{{ getStock(m) }}</span>
        <div class="memory-content">{{ getContent(m) }}</div>
        <el-button class="row-delete" size="small" text type="danger" @click.stop="deleteMemory(m.id)">删除</el-button>
      </div>
      <el-empty v-if="memories.length === 0" description="暂无记忆数据" :image-size="60" />
    </div>

    <!-- 记忆全文 -->
    <el-dialog v-model="detail.visible" :title="detail.title" width="640px" destroy-on-close>
      <div class="memory-detail-content">{{ detail.content }}</div>
    </el-dialog>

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

const detail = reactive({ visible: false, title: '', content: '' })

function openDetail(m) {
  detail.title = `${getTypeLabel(m)} · ${getStock(m) || '通用'}`
  detail.content = getContent(m)
  detail.visible = true
}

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
.memory-view { display: flex; flex-direction: column; gap: 14px; }
.toolbar-row { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; }
.toolbar-spacer { flex: 1; }
.meta-line { font-size: 12px; color: var(--text-3); }

.memory-list { display: flex; flex-direction: column; }
.memory-row {
  display: flex; align-items: baseline; gap: 12px;
  padding: 12px 0; border-bottom: 1px solid var(--line);
  cursor: pointer;
}
.memory-row:hover { background: var(--surface-2); }
.memory-row:focus-visible { outline: 2px solid var(--accent); outline-offset: -2px; }
.memory-row:hover .row-delete, .row-delete:focus-visible { opacity: 1; }
.memory-tag { flex-shrink: 0; }
.memory-stock { font-size: 12px; color: var(--text-3); font-family: monospace; flex-shrink: 0; min-width: 64px; }
.memory-content {
  flex: 1; min-width: 0;
  display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical;
  overflow: hidden;
  font-size: 13px; color: var(--text-2); line-height: 1.6;
}
.row-delete { opacity: 0; transition: opacity 0.15s; flex-shrink: 0; }
.memory-detail-content { font-size: 14px; line-height: 1.8; color: var(--text-2); white-space: pre-wrap; word-break: break-word; }
</style>
