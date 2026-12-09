<template>
  <div class="chat-view">
    <!-- Mobile sidebar toggle -->
    <el-button
      v-if="isMobile"
      class="sidebar-toggle"
      :icon="Fold"
      circle
      @click="sidebarVisible = !sidebarVisible"
    />

    <!-- Sidebar -->
    <transition name="sidebar-slide">
      <div v-show="sidebarVisible" class="chat-sidebar" :class="{ 'is-mobile': isMobile }">
        <div class="sidebar-header">
          <el-button type="primary" class="new-chat-btn" @click="createSession">
            <el-icon><Plus /></el-icon>
            <span>新建对话</span>
          </el-button>
        </div>
        <div class="session-list">
          <div
            v-for="s in sessions"
            :key="s.id"
            class="session-item"
            :class="{ active: s.id === activeSessionId }"
            role="button" tabindex="0"
            :aria-label="`打开对话：${s.title || '新对话'}`"
            @click="selectSession(s)"
            @keydown.enter="selectSession(s)"
            @keydown.space.prevent="selectSession(s)"
          >
            <div class="session-info">
              <div class="session-title">{{ s.title || '新对话' }}</div>
              <div class="session-time">{{ formatSessionTime(s.updatedAt) }}</div>
            </div>
            <el-icon
              class="session-delete"
              role="button" tabindex="0"
              aria-label="删除此对话"
              @click.stop="deleteSession(s)"
              @keydown.enter.stop="deleteSession(s)"
              @keydown.space.prevent.stop="deleteSession(s)"
            ><Delete /></el-icon>
          </div>
          <div v-if="sessions.length === 0" class="session-empty">暂无对话记录</div>
        </div>
      </div>
    </transition>

    <!-- Mobile overlay -->
    <div
      v-if="isMobile && sidebarVisible"
      class="sidebar-overlay"
      @click="sidebarVisible = false"
    />

    <!-- Main chat area -->
    <div class="chat-main">
      <!-- Messages -->
      <div class="messages-area" ref="messagesRef" @scroll="onMessagesScroll">
        <div v-if="messages.length === 0 && !loading" class="empty-state">
          <div class="empty-icon">
            <el-icon :size="44"><ChatDotRound /></el-icon>
          </div>
          <p class="empty-text">开始和投研顾问聊聊吧</p>
          <p class="empty-hint">可以问它关于持仓、行情、历史决策经验等问题</p>
        </div>
        <div
          v-for="(msg, idx) in messages"
          :key="idx"
          class="message-row"
          :class="msg.role"
        >
          <div class="message-bubble">
            <div
              v-if="msg.role === 'assistant'"
              class="message-content markdown-body"
              v-html="renderMarkdown(msg.content)"
            />
            <div v-else class="message-content">{{ msg.content }}</div>
            <div class="message-time">{{ formatMessageTime(msg.createdAt) }}</div>
          </div>
        </div>
        <!-- Thinking indicator -->
        <div v-if="thinking" class="message-row assistant">
          <div class="thinking-indicator">
            <span class="dot"></span>
            <span class="dot"></span>
            <span class="dot"></span>
            <span class="thinking-text">思考中...</span>
          </div>
        </div>
        <button v-if="!stickToBottom" type="button" class="scroll-bottom-btn" @click="scrollToBottom(true)">
          回到底部 ↓
        </button>
      </div>

      <!-- Input area -->
      <div class="input-area">
        <div class="input-row">
          <el-input
            v-model="inputText"
            type="textarea"
            :autosize="{ minRows: 1, maxRows: 4 }"
            placeholder="输入消息，Enter 发送，Shift+Enter 换行"
            :disabled="sending"
            resize="none"
            @keydown="onInputKeydown"
          />
          <el-button
            type="primary"
            class="send-btn"
            :disabled="!inputText.trim() || sending"
            :loading="sending"
            @click="sendMessage"
          >
            {{ sending ? '发送中' : '发送' }}
          </el-button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, onMounted, onUnmounted, nextTick, watch } from 'vue'
import { Plus, Delete, ChatDotRound, Fold } from '@element-plus/icons-vue'
import { marked } from 'marked'
import { ElMessage, ElMessageBox } from 'element-plus'

// ===== State =====
const sessions = ref([])
const activeSessionId = ref(null)
const messages = ref([])
const inputText = ref('')
const sending = ref(false)
const thinking = ref(false)
const loading = ref(false)
const messagesRef = ref(null)
const sidebarVisible = ref(true)
const isMobile = ref(false)

// ===== Markdown =====
function renderMarkdown(text) {
  if (!text) return ''
  return marked(text)
}

// ===== Responsive =====
function checkMobile() {
  isMobile.value = window.innerWidth < 768
  if (isMobile.value) {
    sidebarVisible.value = false
  } else {
    sidebarVisible.value = true
  }
}

// ===== Formatting =====
function formatSessionTime(ts) {
  if (!ts) return ''
  const d = new Date(ts)
  const now = new Date()
  const isToday = d.toDateString() === now.toDateString()
  if (isToday) {
    return d.toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })
  }
  return d.toLocaleDateString('zh-CN', { month: '2-digit', day: '2-digit' })
}

function formatMessageTime(ts) {
  if (!ts) return ''
  const d = new Date(ts)
  return d.toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })
}

// ===== Auto-scroll =====
// 用户上翻阅读时暂停自动跟随，回到底部或发送自己的消息时恢复
const stickToBottom = ref(true)

function onMessagesScroll() {
  const el = messagesRef.value
  if (!el) return
  stickToBottom.value = el.scrollHeight - el.scrollTop - el.clientHeight < 120
}

function scrollToBottom(force = false) {
  if (!force && !stickToBottom.value) return
  stickToBottom.value = true
  nextTick(() => {
    if (messagesRef.value) {
      messagesRef.value.scrollTop = messagesRef.value.scrollHeight
    }
  })
}

watch(messages, () => scrollToBottom(), { deep: true })
watch(thinking, () => scrollToBottom())

// ===== API: Sessions =====
async function loadSessions() {
  try {
    const res = await fetch('/api/chat/sessions')
    if (res.ok) {
      const data = await res.json()
      sessions.value = data.sort((a, b) => new Date(b.updatedAt) - new Date(a.updatedAt))
    }
  } catch (e) {
    console.warn('Failed to load sessions:', e)
  }
}

async function createSession() {
  try {
    const res = await fetch('/api/chat/sessions', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ title: '新对话' })
    })
    if (res.ok) {
      const session = await res.json()
      sessions.value.unshift(session)
      await selectSession(session)
      if (isMobile.value) sidebarVisible.value = false
    }
  } catch (e) {
    ElMessage.error('创建对话失败')
  }
}

async function selectSession(session) {
  activeSessionId.value = session.id
  messages.value = []
  loading.value = true
  if (isMobile.value) sidebarVisible.value = false
  try {
    const res = await fetch(`/api/chat/sessions/${session.id}/messages`)
    if (res.ok) {
      messages.value = await res.json()
      scrollToBottom()
    }
  } catch (e) {
    console.warn('Failed to load messages:', e)
  } finally {
    loading.value = false
  }
}

async function deleteSession(session) {
  try {
    await ElMessageBox.confirm(`确定删除对话「${session.title || '新对话'}」？`, '确认删除', {
      type: 'warning'
    })
    const res = await fetch(`/api/chat/sessions/${session.id}`, { method: 'DELETE' })
    if (res.ok) {
      sessions.value = sessions.value.filter(s => s.id !== session.id)
      if (activeSessionId.value === session.id) {
        activeSessionId.value = null
        messages.value = []
      }
      ElMessage.success('已删除')
    }
  } catch (e) {
    if (e !== 'cancel') {
      ElMessage.error('删除失败')
    }
  }
}

// ===== API: Send Message (SSE: start/delta/done/error) =====
async function sendMessage() {
  const text = inputText.value.trim()
  if (!text || sending.value) return

  // Ensure active session
  if (!activeSessionId.value) {
    await createSession()
    if (!activeSessionId.value) return
  }

  // Add user message to UI immediately
  messages.value.push({
    role: 'user',
    content: text,
    createdAt: new Date().toISOString()
  })
  inputText.value = ''
  sending.value = true
  thinking.value = true
  scrollToBottom(true)

  // Prepare assistant message for streaming
  let assistantContent = ''
  const assistantMsg = {
    role: 'assistant',
    content: '',
    createdAt: new Date().toISOString()
  }

  try {
    const response = await fetch(`/api/chat/sessions/${activeSessionId.value}/messages/stream`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ content: text })
    })

    if (!response.ok) {
      throw new Error(`HTTP ${response.status}`)
    }

    const reader = response.body.getReader()
    const decoder = new TextDecoder()
    let buffer = ''
    let currentEventName = ''
    let messageAdded = false

    const appendChunk = (chunk) => {
      assistantContent += chunk
      if (!messageAdded) {
        messages.value.push(assistantMsg)
        messageAdded = true
      }
      assistantMsg.content = assistantContent
      scrollToBottom()
    }

    while (true) {
      const { done, value } = await reader.read()
      if (done) break

      buffer += decoder.decode(value, { stream: true })
      const lines = buffer.split('\n')
      buffer = lines.pop() || ''

      for (const line of lines) {
        if (line.startsWith('event:')) {
          currentEventName = line.slice(6).trim()
        } else if (line.startsWith('data:')) {
          const rawData = line.slice(5).trim()
          if (!rawData) continue

          if (currentEventName === 'start') {
            thinking.value = true
          } else if (currentEventName === 'delta') {
            // delta 载荷为 JSON 增量 {"type":"message","content":...}
            thinking.value = false
            let chunk = rawData
            try {
              chunk = JSON.parse(rawData).content || ''
            } catch { /* 非JSON增量按原文追加 */ }
            appendChunk(chunk)
          } else if (currentEventName === 'done') {
            thinking.value = false
            loadSessions()
          } else if (currentEventName === 'error') {
            // error 载荷为裸字符串
            thinking.value = false
            ElMessage.error(rawData || '回复出错')
          }
          currentEventName = ''
        }
      }
    }
  } catch (e) {
    console.error('Send message failed:', e)
    const offline = e instanceof TypeError
    ElMessage.error(offline ? '网络连接中断，请确认服务已启动后重试' : '发送失败：' + e.message)
    // Remove empty assistant message if nothing was received
    if (assistantMsg.content === '') {
      const idx = messages.value.indexOf(assistantMsg)
      if (idx >= 0) messages.value.splice(idx, 1)
    }
  } finally {
    sending.value = false
    thinking.value = false
  }
}

// ===== Input handling =====
function onInputKeydown(e) {
  if (e.key === 'Enter' && !e.shiftKey) {
    e.preventDefault()
    sendMessage()
  }
}

// ===== Lifecycle =====
onMounted(() => {
  checkMobile()
  window.addEventListener('resize', checkMobile)
  loadSessions()
})

onUnmounted(() => {
  window.removeEventListener('resize', checkMobile)
})
</script>

<style scoped>
.chat-view {
  display: flex;
  height: calc(100vh - 52px);
  margin: -24px -32px;
  position: relative;
}

/* ===== Sidebar ===== */
.chat-sidebar {
  width: 260px;
  min-width: 260px;
  background: var(--surface);
  border-right: 1px solid var(--line);
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.sidebar-header {
  padding: 16px;
  border-bottom: 1px solid var(--line);
}

.new-chat-btn {
  width: 100%;
  font-weight: 500;
}

.session-list {
  flex: 1;
  overflow-y: auto;
  padding: 8px;
}

.session-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 12px;
  border-radius: 8px;
  cursor: pointer;
  transition: background 0.2s;
  margin-bottom: 4px;
  border-left: 3px solid transparent;
}

.session-item:hover {
  background: var(--surface-2);
}

.session-item:focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: -2px;
}

.session-item.active {
  background: var(--accent-soft);
  border-left-color: var(--accent);
}

.session-info {
  flex: 1;
  min-width: 0;
}

.session-title {
  font-size: 13px;
  font-weight: 500;
  color: var(--text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.session-item.active .session-title {
  color: var(--accent);
}

.session-time {
  font-size: 12px;
  color: var(--text-3);
  margin-top: 2px;
}

.session-delete {
  color: var(--text-3);
  font-size: 14px;
  opacity: 0;
  transition: opacity 0.2s, color 0.2s;
  cursor: pointer;
  flex-shrink: 0;
}

.session-item:hover .session-delete,
.session-delete:focus-visible {
  opacity: 1;
}

.session-delete:focus-visible {
  outline: 2px solid var(--danger);
  border-radius: 4px;
}

.session-delete:hover {
  color: var(--danger);
}

.session-empty {
  text-align: center;
  color: var(--text-3);
  font-size: 13px;
  padding: 32px 16px;
}

/* ===== Main Chat Area ===== */
.chat-main {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-width: 0;
  background: var(--bg);
}

.messages-area {
  flex: 1;
  overflow-y: auto;
  padding: 24px;
  display: flex;
  flex-direction: column;
  gap: 18px;
}

/* 用户上翻阅读时出现，点击回到底部并恢复自动跟随 */
.scroll-bottom-btn {
  position: sticky;
  bottom: 12px;
  align-self: center;
  appearance: none;
  border: 1px solid var(--border);
  background: var(--surface);
  color: var(--text-2);
  font-size: 12px;
  padding: 5px 14px;
  border-radius: 999px;
  cursor: pointer;
  box-shadow: 0 4px 16px rgba(16, 24, 40, 0.12);
}
.scroll-bottom-btn:hover { color: var(--text); border-color: var(--border-strong); }
.scroll-bottom-btn:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; }

/* ===== Empty State ===== */
.empty-state {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
}

.empty-icon {
  color: var(--muted);
  margin-bottom: 8px;
}

.empty-text {
  font-size: 16px;
  font-weight: 500;
  color: var(--text-2);
}

.empty-hint {
  font-size: 13px;
  color: var(--text-3);
}

/* ===== Message Layout：助手无气泡纯文本，用户主色浅底 ===== */
.message-row {
  display: flex;
  width: 100%;
  max-width: 860px;
  margin: 0 auto;
}

.message-row.user {
  justify-content: flex-end;
}

.message-row.assistant {
  justify-content: flex-start;
}

.message-bubble {
  max-width: 78%;
}

.message-row.user .message-bubble {
  max-width: 72%;
  padding: 10px 14px;
  border-radius: 10px;
  background: var(--accent-soft);
}

.message-row.user .message-content {
  color: var(--accent-hover);
  white-space: pre-wrap;
}

.message-row.assistant .message-content {
  max-width: 100%;
}

.message-time {
  font-size: 12px;
  color: var(--text-3);
  margin-top: 6px;
}

.message-row.user .message-time {
  text-align: right;
}

/* ===== Thinking Indicator ===== */
.thinking-indicator {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 4px 0;
}

.dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--muted);
  animation: dot-bounce 1.4s ease-in-out infinite;
}

.dot:nth-child(2) {
  animation-delay: 0.2s;
}

.dot:nth-child(3) {
  animation-delay: 0.4s;
}

@keyframes dot-bounce {
  0%, 80%, 100% {
    opacity: 0.3;
    transform: scale(0.8);
  }
  40% {
    opacity: 1;
    transform: scale(1.1);
  }
}

.thinking-text {
  font-size: 13px;
  color: var(--text-3);
  margin-left: 6px;
}

/* ===== Input Area ===== */
.input-area {
  padding: 16px 24px;
  border-top: 1px solid var(--line);
  background: var(--surface);
}

.input-row {
  display: flex;
  gap: 12px;
  align-items: flex-end;
  max-width: 860px;
  margin: 0 auto;
}

.input-row :deep(.el-textarea) {
  flex: 1;
}

.send-btn {
  min-width: 80px;
  height: 40px;
  font-weight: 500;
  flex-shrink: 0;
}

/* ===== Sidebar Toggle (Mobile) ===== */
.sidebar-toggle {
  position: fixed;
  top: 60px;
  left: 12px;
  z-index: 100;
}

.sidebar-overlay {
  position: fixed;
  inset: 0;
  background: rgba(16, 24, 40, 0.4);
  z-index: 49;
}

/* ===== Mobile sidebar ===== */
.chat-sidebar.is-mobile {
  position: fixed;
  top: 52px;
  left: 0;
  bottom: 0;
  z-index: 50;
  box-shadow: 4px 0 16px rgba(16, 24, 40, 0.12);
}

.sidebar-slide-enter-active,
.sidebar-slide-leave-active {
  transition: transform 0.25s ease;
}

.sidebar-slide-enter-from,
.sidebar-slide-leave-to {
  transform: translateX(-100%);
}

/* ===== Responsive ===== */
/* 负边距必须与 App.vue .app-main 各断点的 padding 严格相等，否则出现横向溢出 */
@media (max-width: 1024px) {
  .chat-view {
    margin: -18px -16px;
  }
}

@media (max-width: 768px) {
  .chat-view {
    margin: -12px;
    /* 顶栏在此断点换行为两行（约 96px），不再固定 52px */
    height: calc(100vh - 96px);
  }

  .messages-area {
    padding: 16px 12px;
  }

  .input-area {
    padding: 12px;
  }

  .message-bubble {
    max-width: 88%;
  }

  .message-row.user .message-bubble {
    max-width: 85%;
  }

  .send-btn {
    min-width: 64px;
  }
}
</style>
