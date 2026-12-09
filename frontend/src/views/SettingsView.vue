<template>
  <div class="settings-view">
    <!-- 左锚点目录 -->
    <aside class="settings-nav">
      <button v-for="s in sections" :key="s.key"
              :class="{ active: activeSection === s.key }"
              @click="scrollToSection(s.key)">{{ s.label }}</button>
    </aside>

    <!-- 右分节内容 -->
    <div class="settings-body">
      <section id="settings-providers" class="settings-section">
        <div class="section-head">
          <h3 class="section-title">模型源管理</h3>
          <el-button type="primary" size="default" @click="openProviderDialog(null)">新增模型源</el-button>
        </div>
        <el-table :data="providers" size="default">
          <el-table-column label="名称" prop="name" width="140" />
          <el-table-column label="类型" width="100">
            <template #default>
              <el-tag type="primary" size="default">API</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="Base URL" prop="baseUrl" min-width="200" show-overflow-tooltip />
          <el-table-column label="API Key 环境变量" prop="apiKeyEnvVar" width="180" show-overflow-tooltip />
          <el-table-column label="默认模型" prop="modelName" width="160" show-overflow-tooltip />
          <el-table-column label="操作" width="180" fixed="right">
            <template #default="{ row }">
              <el-button size="default" link type="primary" @click="openProviderDialog(row)">编辑</el-button>
              <el-button size="default" link type="primary" @click="duplicateProvider(row)">复制</el-button>
              <el-button size="default" link type="danger" @click="deleteProvider(row)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
        <div class="form-tip" style="margin-top: 8px">
          此处管理 OpenAI 兼容的 API 模型源
        </div>
      </section>

      <section id="settings-global" class="settings-section">
        <div class="section-head"><h3 class="section-title">全局默认模型</h3></div>
        <el-form label-width="100px" class="settings-form">
          <el-form-item label="模型源">
            <el-select v-model="globalDefault.providerId" size="default" @change="onGlobalProviderChange">
              <el-option v-for="p in providers" :key="p.id" :label="p.name" :value="String(p.id)" />
            </el-select>
          </el-form-item>
          <el-form-item label="模型">
            <el-input v-model="globalDefault.modelName" :placeholder="globalProviderDefaultModel" />
          </el-form-item>
        </el-form>
        <div class="form-tip">流水线中未单独配置模型源的节点将使用此全局默认</div>
        <div style="margin-top: 12px">
          <el-button type="primary" size="default" @click="saveGlobalDefault" :loading="saving">保存</el-button>
        </div>
      </section>

      <section id="settings-advisor" class="settings-section">
        <div class="section-head"><h3 class="section-title">投研顾问模型</h3></div>
        <el-form label-width="100px" class="settings-form">
          <el-form-item label="模型源">
            <el-select v-model="advisorConfig.providerId" size="default" @change="advisorConfig.modelName = ''">
              <el-option label="全局默认" value="" />
              <el-option v-for="p in providers" :key="p.id" :label="p.name" :value="String(p.id)" />
            </el-select>
          </el-form-item>
          <el-form-item label="模型">
            <el-input v-if="advisorConfig.providerId" v-model="advisorConfig.modelName"
                      :placeholder="advisorProviderDefaultModel" />
            <span v-else class="use-default">跟随全局默认</span>
          </el-form-item>
        </el-form>
        <div class="form-tip">投研顾问是独立的对话式 AI，不参与分析流水线</div>
        <div style="margin-top: 12px">
          <el-button type="primary" size="default" @click="saveAdvisorConfig" :loading="advisorSaving">保存</el-button>
        </div>
      </section>
    </div>

    <!-- 模型源编辑对话框 -->
    <el-dialog v-model="providerDialog.visible"
               :title="providerDialog.isEdit ? '编辑模型源' : providerDialog.isCopy ? '复制模型源' : '新增模型源'"
               width="500px" destroy-on-close>
      <el-form :model="providerDialog.form" label-width="140px">
        <el-form-item label="名称" required>
          <el-input v-model="providerDialog.form.name" placeholder="如: 阿里云百炼" />
        </el-form-item>
        <el-form-item label="类型" required>
          <el-select v-model="providerDialog.form.type" @change="onProviderTypeChange">
            <el-option label="OpenAI 兼容 API" value="openai" />
          </el-select>
        </el-form-item>
        <el-form-item label="Base URL" v-if="providerDialog.form.type === 'openai'">
          <el-input v-model="providerDialog.form.baseUrl" placeholder="https://dashscope.aliyuncs.com/compatible-mode" />
        </el-form-item>
        <el-form-item label="API Key 环境变量" v-if="providerDialog.form.type === 'openai'">
          <el-input v-model="providerDialog.form.apiKeyEnvVar" placeholder="如: AI_BAILIAN_API_KEY" />
          <div class="form-tip">系统将从此环境变量读取 API Key</div>
        </el-form-item>
        <el-form-item label="默认模型" required>
          <el-input v-model="providerDialog.form.modelName" placeholder="如: qwen3.7-plus" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="providerDialog.visible = false">取消</el-button>
        <el-button type="primary" @click="saveProvider" :loading="providerDialog.saving">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { reactive, ref, computed, onMounted } from 'vue'
import axios from 'axios'
import { ElMessage, ElMessageBox } from 'element-plus'

// ===== 锚点目录 =====
const sections = [
  { key: 'providers', label: '模型源' },
  { key: 'global', label: '全局默认' },
  { key: 'advisor', label: '投研顾问' }
]
const activeSection = ref('providers')

function scrollToSection(key) {
  activeSection.value = key
  const el = document.getElementById('settings-' + key)
  if (el) el.scrollIntoView({ block: 'start' })
}

// ===== 模型源 =====
const providers = ref([])
const providerDialog = reactive({
  visible: false,
  isEdit: false,
  isCopy: false,
  editId: null,
  saving: false,
  form: { name: '', type: 'openai', baseUrl: '', apiKeyEnvVar: '', modelName: '' }
})

// ===== 全局默认 =====
const globalDefault = reactive({ providerId: '', modelName: '' })

// ===== 投研顾问 =====
const advisorConfig = reactive({ providerId: '', modelName: '' })
const advisorSaving = ref(false)

const advisorProviderDefaultModel = computed(() => {
  const p = providers.value.find(p => String(p.id) === advisorConfig.providerId)
  return p ? `留空=${p.modelName}` : '留空=提供商默认'
})

const globalProviderDefaultModel = computed(() => {
  const p = providers.value.find(p => String(p.id) === globalDefault.providerId)
  return p ? `留空=${p.modelName}` : '留空=使用提供商默认模型'
})

// ===== 加载数据 =====
async function loadAll() {
  await Promise.all([loadProviders(), loadGlobalDefault(), loadAdvisorConfig()])
}

async function loadProviders() {
  try {
    const { data } = await axios.get('/api/model-providers')
    providers.value = data
  } catch (e) { /* ignore */ }
}

async function loadGlobalDefault() {
  try {
    const { data } = await axios.get('/api/agent-config/global-default')
    globalDefault.providerId = data.providerId || ''
    globalDefault.modelName = data.modelName || ''
  } catch (e) { /* ignore */ }
}

async function loadAdvisorConfig() {
  try {
    const { data } = await axios.get('/api/agent-config')
    const advisor = data.find(c => c.agentId === 'advisor')
    if (advisor) {
      advisorConfig.providerId = advisor.providerId || ''
      advisorConfig.modelName = advisor.modelName || ''
    }
  } catch (e) { /* ignore */ }
}

function onGlobalProviderChange() {
  globalDefault.modelName = ''
}

function onProviderTypeChange() {
  const f = providerDialog.form
  f.baseUrl = ''
  f.apiKeyEnvVar = ''
}

// ===== 模型源 CRUD =====
function openProviderDialog(provider) {
  if (provider) {
    providerDialog.isEdit = true
    providerDialog.isCopy = false
    providerDialog.editId = provider.id
    providerDialog.form = {
      name: provider.name,
      type: provider.type,
      baseUrl: provider.baseUrl || '',
      apiKeyEnvVar: provider.apiKeyEnvVar || '',
      modelName: provider.modelName || ''
    }
  } else {
    providerDialog.isEdit = false
    providerDialog.isCopy = false
    providerDialog.editId = null
    providerDialog.form = { name: '', type: 'openai', baseUrl: '', apiKeyEnvVar: '', modelName: '' }
  }
  providerDialog.visible = true
}

function duplicateProvider(provider) {
  providerDialog.isEdit = false
  providerDialog.isCopy = true
  providerDialog.editId = null
  providerDialog.form = {
    name: provider.name + ' (副本)',
    type: provider.type,
    baseUrl: provider.baseUrl || '',
    apiKeyEnvVar: provider.apiKeyEnvVar || '',
    modelName: provider.modelName || ''
  }
  providerDialog.visible = true
}

async function saveProvider() {
  const f = providerDialog.form
  if (!f.name || !f.modelName) {
    ElMessage.warning('名称和默认模型不能为空')
    return
  }
  providerDialog.saving = true
  try {
    if (providerDialog.isEdit) {
      await axios.put(`/api/model-providers/${providerDialog.editId}`, f)
      ElMessage.success('模型源已更新')
    } else {
      await axios.post('/api/model-providers', f)
      ElMessage.success('模型源已添加')
    }
    providerDialog.visible = false
    await loadProviders()
  } catch (e) {
    ElMessage.error('保存失败: ' + (e.response?.data?.error || e.message))
  } finally {
    providerDialog.saving = false
  }
}

async function deleteProvider(provider) {
  try {
    await ElMessageBox.confirm(`确定删除模型源「${provider.name}」？`, '确认删除', { type: 'warning' })
    await axios.delete(`/api/model-providers/${provider.id}`)
    ElMessage.success('已删除')
    await loadProviders()
  } catch (e) {
    if (e !== 'cancel') {
      ElMessage.error('删除失败: ' + (e.response?.data?.error || e.message))
    }
  }
}

// ===== 保存全局默认 =====
const saving = ref(false)
async function saveGlobalDefault() {
  saving.value = true
  try {
    await axios.put('/api/agent-config/global-default', {
      providerId: globalDefault.providerId,
      modelName: globalDefault.modelName || ''
    })
    ElMessage.success('全局默认已保存')
  } catch (e) {
    ElMessage.error('保存失败')
  } finally {
    saving.value = false
  }
}

async function saveAdvisorConfig() {
  advisorSaving.value = true
  try {
    await axios.put('/api/agent-config/batch', [{
      agentId: 'advisor',
      providerId: advisorConfig.providerId || '',
      modelName: advisorConfig.modelName || ''
    }])
    ElMessage.success('投研顾问模型已保存')
  } catch (e) {
    ElMessage.error('保存失败')
  } finally {
    advisorSaving.value = false
  }
}

onMounted(loadAll)
</script>

<style scoped>
.settings-view { display: flex; gap: 36px; align-items: flex-start; }

.settings-nav {
  width: 120px; flex-shrink: 0;
  display: flex; flex-direction: column; gap: 2px;
  position: sticky; top: 76px;
}
.settings-nav button {
  appearance: none; border: none; background: transparent; cursor: pointer;
  text-align: left; font-size: 13px; color: var(--text-3);
  padding: 8px 12px; border-radius: 6px;
  border-left: 2px solid transparent;
}
.settings-nav button:hover { color: var(--text); background: var(--surface-2); }
.settings-nav button:focus-visible { outline: 2px solid var(--accent); outline-offset: -2px; }
.settings-nav button.active {
  color: var(--accent-text); font-weight: 500;
  border-left-color: var(--accent);
  background: var(--accent-soft);
}

.settings-body { flex: 1; min-width: 0; }
.settings-section { padding-bottom: 26px; scroll-margin-top: 76px; }
.settings-section + .settings-section { border-top: 1px solid var(--line); padding-top: 22px; }
.settings-form { max-width: 500px; }
.form-tip { font-size: 12px; color: var(--text-3); margin-top: 4px; }
.use-default { font-size: 12px; color: var(--text-3); font-style: italic; }

@media (max-width: 768px) {
  .settings-view { flex-direction: column; gap: 16px; }
  .settings-nav {
    position: static; width: 100%;
    flex-direction: row; flex-wrap: wrap;
  }
}
</style>
