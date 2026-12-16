<template>
  <div class="pipeline-view">
    <div class="section-head">
      <h3 class="section-title">分析流水线编排</h3>
      <div class="header-actions">
        <el-button size="default" @click="loadNodes">刷新</el-button>
        <el-button type="primary" size="default" @click="openCreate">新增节点</el-button>
      </div>
    </div>

    <!-- 阶段流 -->
    <div class="pipeline-flow">
      <div v-for="(stage, idx) in stages" :key="idx" class="stage-row">
        <div class="stage-rail">
          <span class="stage-num">{{ idx + 1 }}</span>
          <span v-if="idx < stages.length - 1" class="stage-line"></span>
        </div>
        <div class="stage-body">
          <div class="stage-meta">
            <span v-if="stage[0].stageType === 'DEBATE'" class="stage-type">辩论 ×{{ stage[0].debateRounds || 2 }}轮</span>
            <span v-else class="stage-type">{{ stage.length > 1 ? `并行 ${stage.length} 个节点` : '串行' }}</span>
          </div>
          <div class="node-chips">
            <el-dropdown v-for="node in stage" :key="node.id" trigger="click"
                         @command="(cmd) => onNodeCommand(cmd, node, idx)">
              <div class="node-chip" :class="{ disabled: !node.enabled }">
                <span class="ctx-dot" :class="contextClass(node.contextType)"></span>
                <span class="chip-name">{{ node.displayName }}</span>
                <span class="chip-ctx">{{ contextLabel(node.contextType) }}</span>
                <el-icon class="chip-more"><MoreFilled /></el-icon>
              </div>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="edit">编辑</el-dropdown-item>
                  <el-dropdown-item command="toggle">{{ node.enabled ? '停用' : '启用' }}</el-dropdown-item>
                  <el-dropdown-item command="up" :disabled="idx === 0">上移</el-dropdown-item>
                  <el-dropdown-item command="down" :disabled="idx === stages.length - 1">下移</el-dropdown-item>
                  <el-dropdown-item command="delete" divided>删除</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </div>
        </div>
      </div>
      <el-empty v-if="stages.length === 0" description="暂无节点" :image-size="60" />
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
            <el-option label="最终决策 (全部上下文)" value="CIO" />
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
import { MoreFilled } from '@element-plus/icons-vue'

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
    ANALYST_FUNDAMENTAL: '基本面', DEBATE: '辩论', DECISION: '决策', TRADER: '计划', RISK: '风控', CIO: '最终决策', CUSTOM: '自定义'
  }
  return map[type] || type
}

function contextClass(type) {
  if (type.startsWith('ANALYST')) return 'ctx-analyst'
  if (type === 'DEBATE') return 'ctx-debate'
  if (type === 'DECISION') return 'ctx-decision'
  if (type === 'TRADER') return 'ctx-trader'
  if (type === 'RISK') return 'ctx-risk'
  if (type === 'CIO') return 'ctx-decision'
  return 'ctx-custom'
}

async function onNodeCommand(cmd, node, stageIdx) {
  if (cmd === 'edit') openEdit(node)
  else if (cmd === 'toggle') await toggleNode(node)
  else if (cmd === 'up') await moveNode(node, -1)
  else if (cmd === 'down') await moveNode(node, 1)
  else if (cmd === 'delete') await deleteNode(node)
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
    await loadNodes()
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
  // PUT 缺失的字段会被后端实体默认值覆盖（stageType→AUTO、debateRounds→2），必须传全量
  try {
    await axios.put(`/api/pipeline/${node.id}`, {
      nodeKey: node.nodeKey,
      displayName: node.displayName,
      contextType: node.contextType,
      stageOrder: newStage,
      stageType: node.stageType || 'AUTO',
      debateRounds: node.debateRounds || 2,
      providerId: node.providerId || '',
      modelName: node.modelName || '',
      systemPrompt: node.systemPrompt || '',
      positionInStage: node.positionInStage ?? 0
    })
    await loadNodes()
  } catch (e) { ElMessage.error('移动失败') }
}

onMounted(() => { loadNodes(); loadProviders() })
</script>

<style scoped>
.pipeline-view { display: flex; flex-direction: column; gap: 20px; }
.header-actions { display: flex; gap: 8px; }

.pipeline-flow { max-width: 860px; }
.stage-row { display: flex; gap: 14px; }
.stage-rail { display: flex; flex-direction: column; align-items: center; width: 26px; flex-shrink: 0; }
.stage-num {
  width: 24px; height: 24px; border-radius: 50%; display: flex; align-items: center; justify-content: center;
  background: var(--accent-soft); color: var(--accent); font-size: 12px; font-weight: 700;
  flex-shrink: 0;
}
.stage-line { flex: 1; width: 2px; background: var(--line); margin: 4px 0; min-height: 18px; }

.stage-body { flex: 1; min-width: 0; padding-bottom: 22px; }
.stage-meta { margin-bottom: 8px; }
.stage-type { font-size: 12px; color: var(--text-3); }

.node-chips { display: flex; gap: 10px; flex-wrap: wrap; }
.node-chip {
  display: inline-flex; align-items: center; gap: 8px;
  padding: 7px 12px;
  border: 1px solid var(--border); border-radius: 8px;
  background: var(--surface);
  cursor: pointer;
  transition: border-color 0.15s;
}
.node-chip:hover { border-color: var(--border-strong); }
.node-chip.disabled { opacity: 0.45; }
.node-chip.disabled .chip-name { text-decoration: line-through; }
.ctx-dot { width: 8px; height: 8px; border-radius: 50%; flex-shrink: 0; }
.ctx-analyst { background: var(--accent); }
.ctx-debate { background: var(--warning); }
.ctx-decision { background: var(--success); }
.ctx-trader { background: #0e7490; }
.ctx-risk { background: var(--danger); }
.ctx-custom { background: var(--muted); }
.chip-name { font-size: 13px; font-weight: 500; color: var(--text); }
.chip-ctx { font-size: 11px; color: var(--text-3); }
.chip-more { font-size: 12px; color: var(--text-3); }

.form-hint { font-size: 12px; color: var(--text-3); margin-left: 12px; }
</style>
