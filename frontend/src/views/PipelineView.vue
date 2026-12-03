<template>
  <div class="pipeline-view">
    <div class="pipeline-header">
      <h2 class="page-title">分析流水线编排</h2>
      <div class="header-actions">
        <el-button size="default" @click="loadNodes">刷新</el-button>
        <el-button type="primary" size="default" @click="openCreate">新增节点</el-button>
      </div>
    </div>

    <!-- 流水线可视化 -->
    <div class="pipeline-stages">
      <div v-for="(stage, idx) in stages" :key="idx" class="stage-block">
        <div class="stage-label">
          <span class="stage-num">{{ idx + 1 }}</span>
          <span class="stage-type" v-if="stage[0].stageType === 'DEBATE'">辩论 ×{{ stage[0].debateRounds || 2 }}轮</span>
          <span class="stage-type" v-else>{{ stage.length > 1 ? '并行' : '串行' }}</span>
        </div>
        <div class="stage-nodes" :class="{ parallel: stage.length > 1 }">
          <div v-for="node in stage" :key="node.id"
               class="node-card" :class="{ disabled: !node.enabled }">
            <div class="node-top">
              <span class="node-name">{{ node.displayName }}</span>
              <el-switch v-model="node.enabled" size="small" @change="toggleNode(node)" />
            </div>
            <div class="node-meta">
              <el-tag size="small" :type="contextTagType(node.contextType)" effect="plain">
                {{ contextLabel(node.contextType) }}
              </el-tag>
              <span class="node-key">{{ node.nodeKey }}</span>
            </div>
            <div class="node-actions">
              <el-button size="small" text type="primary" @click="openEdit(node)">编辑</el-button>
              <el-button size="small" text type="warning" @click="moveNode(node, -1)" :disabled="idx === 0">上移</el-button>
              <el-button size="small" text type="warning" @click="moveNode(node, 1)" :disabled="idx === stages.length - 1">下移</el-button>
              <el-button size="small" text type="danger" @click="deleteNode(node)">删除</el-button>
            </div>
          </div>
        </div>
        <div v-if="idx < stages.length - 1" class="stage-arrow">↓</div>
      </div>
    </div>

    <!-- 编辑/新建对话框 -->
    <el-dialog v-model="dialog.visible" :title="dialog.isEdit ? '编辑节点' : '新增节点'" width="680px" destroy-on-close>
      <el-form :model="dialog.form" label-width="100px" label-position="left">
        <el-form-item label="节点标识" v-if="!dialog.isEdit">
          <el-input v-model="dialog.form.nodeKey" placeholder="如: my_analyst (英文下划线)" />
        </el-form-item>
        <el-form-item label="显示名称">
          <el-input v-model="dialog.form.displayName" placeholder="如: 技术面分析师" />
        </el-form-item>
        <el-form-item label="上下文类型">
          <el-select v-model="dialog.form.contextType" style="width: 100%">
            <el-option label="技术面数据 (K线+指标)" value="ANALYST_MARKET" />
            <el-option label="消息面数据 (新闻+快讯)" value="ANALYST_NEWS" />
            <el-option label="情绪面数据 (涨跌+板块)" value="ANALYST_SOCIAL" />
            <el-option label="基本面数据 (PE/PB/市值)" value="ANALYST_FUNDAMENTAL" />
            <el-option label="辩论 (研报+辩论历史)" value="DEBATE" />
            <el-option label="投资决策 (四份研报)" value="DECISION" />
            <el-option label="交易计划 (决策+技术面)" value="TRADER" />
            <el-option label="风控决策 (全部上下文)" value="RISK" />
            <el-option label="自定义 (所有可用数据)" value="CUSTOM" />
          </el-select>
        </el-form-item>
        <el-form-item label="阶段序号">
          <el-input-number v-model="dialog.form.stageOrder" :min="1" :max="10" />
          <span class="form-hint">相同序号的节点并行执行</span>
        </el-form-item>
        <el-form-item label="阶段类型">
          <el-select v-model="dialog.form.stageType" style="width: 160px">
            <el-option label="自动" value="AUTO" />
            <el-option label="辩论模式" value="DEBATE" />
          </el-select>
          <el-input-number v-if="dialog.form.stageType === 'DEBATE'"
            v-model="dialog.form.debateRounds" :min="1" :max="5" style="margin-left: 12px; width: 100px" />
          <span v-if="dialog.form.stageType === 'DEBATE'" class="form-hint">轮</span>
        </el-form-item>
        <el-form-item label="模型源">
          <el-select v-model="dialog.form.providerId" clearable placeholder="跟随全局">
            <el-option v-for="p in providers" :key="p.id" :label="p.name" :value="String(p.id)" />
          </el-select>
        </el-form-item>
        <el-form-item label="System Prompt">
          <el-input v-model="dialog.form.systemPrompt" type="textarea" :rows="14"
                    placeholder="定义这个 Agent 的角色、分析方法和输出格式..." />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog.visible = false">取消</el-button>
        <el-button type="primary" @click="saveNode" :loading="dialog.saving">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue'
import axios from 'axios'
import { ElMessage, ElMessageBox } from 'element-plus'

const nodes = ref([])
const providers = ref([])

const dialog = reactive({
  visible: false, isEdit: false, editId: null, saving: false,
  form: { nodeKey: '', displayName: '', contextType: 'CUSTOM', stageOrder: 1, stageType: 'AUTO', debateRounds: 2, providerId: '', modelName: '', systemPrompt: '' }
})

// 按 stageOrder 分组
const stages = computed(() => {
  const map = new Map()
  for (const n of nodes.value) {
    if (!map.has(n.stageOrder)) map.set(n.stageOrder, [])
    map.get(n.stageOrder).push(n)
  }
  return [...map.entries()].sort((a, b) => a[0] - b[0]).map(([, v]) =>
    v.sort((a, b) => a.positionInStage - b.positionInStage)
  )
})

function contextLabel(type) {
  const map = {
    ANALYST_MARKET: '技术面', ANALYST_NEWS: '消息面', ANALYST_SOCIAL: '情绪面',
    ANALYST_FUNDAMENTAL: '基本面', DEBATE: '辩论', DECISION: '决策', TRADER: '计划', RISK: '风控', CUSTOM: '自定义'
  }
  return map[type] || type
}

function contextTagType(type) {
  if (type.startsWith('ANALYST')) return 'primary'
  if (type === 'DECISION') return 'success'
  if (type === 'TRADER') return 'warning'
  if (type === 'RISK') return 'danger'
  return 'info'
}

async function loadNodes() {
  try {
    const { data } = await axios.get('/api/pipeline')
    nodes.value = data
  } catch (e) { ElMessage.error('加载流水线失败') }
}

async function loadProviders() {
  try {
    const { data } = await axios.get('/api/model-providers')
    providers.value = data
  } catch (e) { /* ignore */ }
}

function openCreate() {
  dialog.isEdit = false
  dialog.editId = null
  dialog.form = { nodeKey: '', displayName: '', contextType: 'CUSTOM', stageOrder: stages.value.length + 1, stageType: 'AUTO', debateRounds: 2, providerId: '', modelName: '', systemPrompt: '' }
  dialog.visible = true
}

function openEdit(node) {
  dialog.isEdit = true
  dialog.editId = node.id
  dialog.form = {
    nodeKey: node.nodeKey, displayName: node.displayName, contextType: node.contextType,
    stageOrder: node.stageOrder, stageType: node.stageType || 'AUTO', debateRounds: node.debateRounds || 2,
    providerId: node.providerId || '', modelName: node.modelName || '',
    systemPrompt: node.systemPrompt || ''
  }
  dialog.visible = true
}

async function saveNode() {
  const f = dialog.form
  if (!f.displayName || !f.contextType) {
    ElMessage.warning('名称和上下文类型不能为空')
    return
  }
  if (!dialog.isEdit && !f.nodeKey) {
    ElMessage.warning('节点标识不能为空')
    return
  }
  dialog.saving = true
  try {
    if (dialog.isEdit) {
      await axios.put(`/api/pipeline/${dialog.editId}`, f)
      ElMessage.success('已保存')
    } else {
      await axios.post('/api/pipeline', { ...f, positionInStage: 0, enabled: true })
      ElMessage.success('已添加')
    }
    dialog.visible = false
    await loadNodes()
  } catch (e) {
    ElMessage.error('保存失败: ' + (e.response?.data?.message || e.message))
  } finally { dialog.saving = false }
}

async function toggleNode(node) {
  try {
    await axios.put(`/api/pipeline/${node.id}/toggle`)
  } catch (e) { ElMessage.error('操作失败') }
}

async function deleteNode(node) {
  try {
    await ElMessageBox.confirm(`确定删除「${node.displayName}」？`, '确认', { type: 'warning' })
    await axios.delete(`/api/pipeline/${node.id}`)
    ElMessage.success('已删除')
    await loadNodes()
  } catch (e) { if (e !== 'cancel') ElMessage.error('删除失败') }
}

async function moveNode(node, direction) {
  const newStage = node.stageOrder + direction
  try {
    await axios.put(`/api/pipeline/${node.id}`, { stageOrder: newStage, positionInStage: 0 })
    await loadNodes()
  } catch (e) { ElMessage.error('移动失败') }
}

onMounted(() => { loadNodes(); loadProviders() })
</script>

<style scoped>
.pipeline-view { display: flex; flex-direction: column; gap: 20px; }
.pipeline-header { display: flex; justify-content: space-between; align-items: center; }
.page-title { font-size: 18px; font-weight: 700; color: #f5f6f7; }
.header-actions { display: flex; gap: 8px; }

.pipeline-stages { display: flex; flex-direction: column; align-items: center; gap: 4px; }
.stage-block { width: 100%; max-width: 900px; }
.stage-label { display: flex; align-items: center; gap: 8px; margin-bottom: 8px; }
.stage-num {
  width: 24px; height: 24px; border-radius: 50%; display: flex; align-items: center; justify-content: center;
  background: rgba(139,92,246,0.15); color: #8b5cf6; font-size: 12px; font-weight: 700;
}
.stage-type { font-size: 12px; color: #71717a; }

.stage-nodes { display: flex; gap: 12px; flex-wrap: wrap; }
.stage-nodes.parallel { border: 1px dashed rgba(139,92,246,0.3); border-radius: 10px; padding: 12px; }

.node-card {
  flex: 1; min-width: 200px; max-width: 280px;
  background: #16181d; border: 1px solid rgba(255,255,255,0.10); border-radius: 10px;
  padding: 14px; transition: border-color 0.2s;
}
.node-card:hover { border-color: #3f3f46; }
.node-card.disabled { opacity: 0.45; }
.node-top { display: flex; justify-content: space-between; align-items: center; margin-bottom: 8px; }
.node-name { font-size: 14px; font-weight: 600; color: #f5f6f7; }
.node-meta { display: flex; align-items: center; gap: 8px; margin-bottom: 10px; }
.node-key { font-size: 11px; color: #71717a; font-family: monospace; }
.node-actions { display: flex; gap: 2px; flex-wrap: wrap; }

.stage-arrow { text-align: center; color: #3f3f46; font-size: 18px; padding: 4px 0; }

.form-hint { font-size: 12px; color: #71717a; margin-left: 12px; }
</style>
