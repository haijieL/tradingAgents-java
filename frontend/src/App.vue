<template>
  <el-container class="app-container">
    <el-header class="app-header">
      <div class="header-left">
        <div class="logo-icon">
          <svg viewBox="0 0 28 28" width="18" height="18" fill="none">
            <circle cx="14" cy="6" r="3.2" stroke="currentColor" stroke-width="1.8"/>
            <circle cx="5.5" cy="20" r="3.2" stroke="currentColor" stroke-width="1.8"/>
            <circle cx="22.5" cy="20" r="3.2" stroke="currentColor" stroke-width="1.8"/>
            <path d="M12 8.8L7.2 17.2M16 8.8l4.8 8.4M8.7 20h10.6" stroke="currentColor" stroke-width="1.5" stroke-linecap="round"/>
          </svg>
        </div>
        <h1 class="app-title">投研专家组</h1>
      </div>
      <el-menu mode="horizontal" :default-active="route.path" router :ellipsis="false" class="nav-menu">
        <el-menu-item index="/">智能分析</el-menu-item>
        <el-menu-item index="/market">行情数据</el-menu-item>
        <el-menu-item index="/reports">历史报告</el-menu-item>
        <el-menu-item index="/trading">模拟交易</el-menu-item>
        <el-menu-item index="/chat">投研顾问</el-menu-item>
        <el-sub-menu index="/config" :class="{ 'config-active': isConfigRoute }">
          <template #title>配置</template>
          <el-menu-item index="/pipeline">流水线</el-menu-item>
          <el-menu-item index="/memories">经验库</el-menu-item>
          <el-menu-item index="/settings">系统设置</el-menu-item>
        </el-sub-menu>
      </el-menu>
    </el-header>
    <el-main class="app-main">
      <router-view v-slot="{ Component }">
        <keep-alive>
          <component :is="Component" />
        </keep-alive>
      </router-view>
    </el-main>
  </el-container>
</template>

<script setup>
import { computed } from 'vue'
import { useRoute } from 'vue-router'

const route = useRoute()
const isConfigRoute = computed(() =>
  ['/pipeline', '/memories', '/settings'].includes(route.path)
)
</script>

<style>
* { margin: 0; padding: 0; box-sizing: border-box; }
html { font-size: 15px; }
body {
  font-family: 'Inter', -apple-system, BlinkMacSystemFont, 'Segoe UI', 'PingFang SC', 'Microsoft YaHei', sans-serif;
  background: var(--bg);
  color: var(--text);
  font-size: 15px;
  line-height: 1.6;
  -webkit-font-smoothing: antialiased;
  text-rendering: optimizeLegibility;
}

.app-container { min-height: 100vh; }
.app-header {
  display: flex; align-items: center; justify-content: space-between;
  padding: 0 32px;
  background: var(--surface);
  height: 52px;
  border-bottom: 1px solid var(--line);
  box-shadow: 0 1px 3px rgba(16, 24, 40, 0.04);
  position: sticky; top: 0; z-index: 100;
}
.header-left { display: flex; align-items: center; gap: 10px; }
.logo-icon {
  display: flex; align-items: center; justify-content: center;
  width: 30px; height: 30px; border-radius: 8px;
  background: var(--accent-soft);
  color: var(--accent);
}
.app-title { font-size: 16px; font-weight: 700; color: var(--text); letter-spacing: 0.2px; }

.nav-menu {
  border-bottom: none;
  background: transparent;
  --el-menu-item-height: 51px;
}
.nav-menu .el-menu-item {
  color: var(--text-2);
  font-size: 14px;
  font-weight: 500;
  border-bottom: 2px solid transparent;
  transition: color 0.15s ease;
}
.nav-menu .el-menu-item:hover { color: var(--text); background: var(--surface-2); }
.nav-menu .el-menu-item.is-active {
  color: var(--accent-text);
  border-bottom: 2px solid var(--accent);
  background: transparent;
}
.nav-menu .el-sub-menu__title {
  color: var(--text-2);
  font-size: 14px;
  font-weight: 500;
  border-bottom: 2px solid transparent;
}
.nav-menu .el-sub-menu__title:hover { color: var(--text); background: var(--surface-2); }
.nav-menu .config-active .el-sub-menu__title {
  color: var(--accent-text);
  border-bottom: 2px solid var(--accent);
}

.app-main {
  padding: 24px 32px;
  max-width: 1180px;
  margin: 0 auto;
  width: 100%;
  overflow: visible;
}

/* ===== 表格：无表头底色，发丝线行分隔 ===== */
.el-table {
  font-size: 14px;
  --el-table-header-bg-color: transparent;
  --el-table-tr-bg-color: transparent;
  --el-table-bg-color: transparent;
  --el-table-row-hover-bg-color: var(--surface-2);
  --el-table-border-color: var(--line);
  --el-table-header-text-color: var(--text-3);
  --el-table-text-color: var(--text-2);
}
.el-table th.el-table__cell { font-size: 12px; font-weight: 600; }
.el-table__empty-text { color: var(--text-3); }

/* ===== 其余组件轻量微调 ===== */
.el-card { border-radius: 10px; border-color: var(--line); box-shadow: none; }
.el-card__header { font-size: 13.5px; font-weight: 600; color: var(--text); }
.el-button { font-weight: 500; }
/* 文字/链接按钮是小字文本，用可达蓝而不是按钮底色蓝 */
.el-button--primary.is-link, .el-button--primary.is-text { color: var(--accent-text); }
.el-tag { border-radius: 6px; font-size: 12px; }
.el-dialog { border-radius: 12px; }
.el-dialog__title { font-size: 15px; font-weight: 600; color: var(--text); }
.el-message-box { border-radius: 12px; }
.el-drawer__header { font-size: 15px; font-weight: 600; color: var(--text); margin-bottom: 12px; }

/* ===== markdown 阅读排版（研报/对话共用） ===== */
.markdown-body { font-size: 14px; line-height: 1.75; color: var(--text-2); word-break: break-word; }
.markdown-body h1, .markdown-body h2, .markdown-body h3, .markdown-body h4 {
  margin: 14px 0 8px;
  color: var(--text);
  font-weight: 600;
}
.markdown-body h1 { font-size: 17px; }
.markdown-body h2 { font-size: 16px; }
.markdown-body h3 {
  font-size: 15px;
  padding-left: 10px;
  border-left: 3px solid var(--accent);
}
.markdown-body p { margin: 6px 0; }
.markdown-body ul, .markdown-body ol { padding-left: 20px; margin: 6px 0; }
.markdown-body li { margin: 3px 0; }
.markdown-body code {
  background: var(--surface-2);
  padding: 2px 6px;
  border-radius: 4px;
  font-size: 13px;
  color: var(--accent-hover);
}
.markdown-body pre {
  background: var(--surface-2);
  border: 1px solid var(--line);
  border-radius: 8px;
  padding: 12px 16px;
  overflow-x: auto;
  margin: 8px 0;
}
.markdown-body pre code { background: none; padding: 0; color: var(--text-2); }
.markdown-body table { border-collapse: collapse; width: 100%; margin: 8px 0; }
/* 表头不换行：auto 布局下每列至少容纳表头宽度，避免窄列被挤成一字一行 */
.markdown-body th { white-space: nowrap; }
.markdown-body th, .markdown-body td {
  padding: 6px 10px;
  font-size: 13px;
  text-align: left;
  border-bottom: 1px solid var(--line);
}
.markdown-body th { color: var(--text-3); font-weight: 600; border-bottom: 1px solid var(--border-strong); }
.markdown-body tbody tr:nth-child(2n) { background: var(--surface-2); }
.markdown-body blockquote {
  border-left: 3px solid var(--accent);
  margin: 8px 0;
  padding: 4px 12px;
  color: var(--text-3);
  background: var(--surface-2);
  border-radius: 0 6px 6px 0;
}
.markdown-body a { color: var(--accent); text-decoration: none; }
.markdown-body a:hover { text-decoration: underline; }
.markdown-body strong { color: var(--text); }
.markdown-body hr { border: none; border-top: 1px solid var(--line); margin: 12px 0; }
.markdown-body .no-data { color: var(--text-3); font-style: italic; }

/* ===== 分组小标题（页面分区通用） ===== */
.section-title { font-size: 13px; font-weight: 600; color: var(--text); letter-spacing: 0.2px; }
.section-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 12px; }

/* ===== 滚动条 ===== */
::-webkit-scrollbar { width: 6px; height: 6px; }
::-webkit-scrollbar-thumb { background: var(--border-strong); border-radius: 3px; }
::-webkit-scrollbar-thumb:hover { background: var(--muted); }
::-webkit-scrollbar-track { background: transparent; }

/* ===== 系统"减少动态效果"开启时关闭动画与过渡 ===== */
@media (prefers-reduced-motion: reduce) {
  *, *::before, *::after {
    animation-duration: 0.01ms !important;
    animation-iteration-count: 1 !important;
    transition-duration: 0.01ms !important;
    scroll-behavior: auto !important;
  }
}

/* ===== 响应式 ===== */
@media (max-width: 1024px) {
  .app-header { padding: 0 16px; }
  .app-main { padding: 18px 16px; }
}
@media (max-width: 768px) {
  html { font-size: 14px; }
  body { font-size: 14px; }
  .app-header {
    flex-wrap: wrap; height: auto; padding: 10px 12px; gap: 8px;
    position: static;
  }
  .header-left { width: 100%; justify-content: center; }
  .nav-menu { width: 100%; justify-content: center; --el-menu-item-height: 38px; }
  .nav-menu .el-menu-item, .nav-menu .el-sub-menu__title { font-size: 13px; padding: 0 10px; }
  .app-main { padding: 12px; }
  .el-table { font-size: 13px; }
  .el-button { font-size: 13px; }
}
@media (max-width: 480px) {
  .app-title { font-size: 15px; }
  .nav-menu .el-menu-item, .nav-menu .el-sub-menu__title { font-size: 12px; padding: 0 6px; }
  .logo-icon { width: 26px; height: 26px; }
  .logo-icon svg { width: 15px; height: 15px; }
}
</style>
