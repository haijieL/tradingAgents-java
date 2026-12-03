<template>
  <el-container class="app-container">
    <el-header class="app-header">
      <div class="header-left">
        <div class="logo-icon">
          <svg viewBox="0 0 28 28" width="20" height="20" fill="none">
            <circle cx="14" cy="6" r="3.2" stroke="currentColor" stroke-width="1.8"/>
            <circle cx="5.5" cy="20" r="3.2" stroke="currentColor" stroke-width="1.8"/>
            <circle cx="22.5" cy="20" r="3.2" stroke="currentColor" stroke-width="1.8"/>
            <path d="M12 8.8L7.2 17.2M16 8.8l4.8 8.4M8.7 20h10.6" stroke="currentColor" stroke-width="1.5" stroke-linecap="round"/>
          </svg>
        </div>
        <div class="title-group">
          <h1 class="app-title">投研专家组</h1>
          <span class="app-subtitle">实时信息驱动 · 多专家对抗辩论 · 持续进化</span>
        </div>
      </div>
      <el-menu mode="horizontal" :default-active="route.path" router :ellipsis="false" class="nav-menu">
        <el-menu-item index="/">智能分析</el-menu-item>
        <el-menu-item index="/market">行情数据</el-menu-item>
        <el-menu-item index="/trading">模拟交易</el-menu-item>
        <el-menu-item index="/reports">历史报告</el-menu-item>
        <el-menu-item index="/pipeline">流水线</el-menu-item>
        <el-menu-item index="/memories">经验库</el-menu-item>
        <el-menu-item index="/chat"><el-icon style="margin-right:4px"><ChatDotRound /></el-icon>投研顾问</el-menu-item>
        <el-menu-item index="/settings">系统设置</el-menu-item>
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
import { useRoute } from 'vue-router'
import { ChatDotRound } from '@element-plus/icons-vue'
const route = useRoute()
</script>

<style>
* { margin: 0; padding: 0; box-sizing: border-box; }
:root {
  --bg: #090a0b;
  --surface: #101114;
  --surface-2: #16181d;
  --panel: #14161a;
  --border: rgba(255,255,255,0.08);
  --border-strong: rgba(255,255,255,0.16);
  --text: #f5f6f7;
  --text-2: #c9cdd4;
  --text-3: #a1a1aa;
  --muted: #71717a;
  --accent: #8b5cf6;
  --accent-hover: #7c3aed;
  --accent-soft: rgba(139,92,246,0.12);
  --accent-border: rgba(139,92,246,0.35);
}
html { font-size: 15px; }
body {
  font-family: 'Inter', -apple-system, BlinkMacSystemFont, 'Segoe UI', 'PingFang SC', 'Microsoft YaHei', sans-serif;
  background: var(--bg);
  background-image:
    radial-gradient(900px circle at 15% -10%, rgba(139,92,246,0.10), transparent 55%),
    radial-gradient(800px circle at 85% -5%, rgba(59,130,246,0.06), transparent 50%);
  background-attachment: fixed;
  color: var(--text);
  font-size: 15px; line-height: 1.6;
  -webkit-font-smoothing: antialiased; text-rendering: optimizeLegibility;
}
.app-container { min-height: 100vh; }
.app-header {
  display: flex; align-items: center; justify-content: space-between;
  padding: 0 32px;
  background: rgba(9,10,11,0.72);
  backdrop-filter: blur(14px); -webkit-backdrop-filter: blur(14px);
  height: 60px;
  border-bottom: 1px solid var(--border);
  position: sticky; top: 0; z-index: 100;
}
.header-left { display: flex; align-items: center; gap: 12px; }
.logo-icon {
  display: flex; align-items: center; justify-content: center;
  width: 34px; height: 34px; border-radius: 10px;
  background: linear-gradient(135deg, rgba(139,92,246,0.22), rgba(124,58,237,0.10));
  border: 1px solid var(--accent-border);
  color: #c4b5fd;
  box-shadow: 0 0 18px rgba(139,92,246,0.25);
}
.title-group { display: flex; align-items: baseline; gap: 12px; }
.app-title {
  font-size: 18px; font-weight: 700; letter-spacing: 0.3px;
  background: linear-gradient(90deg, #ffffff, #c4b5fd);
  -webkit-background-clip: text; background-clip: text; color: transparent;
}
.app-subtitle { font-size: 12px; color: var(--muted); letter-spacing: 0.3px; }
.nav-menu {
  border-bottom: none; background: transparent;
  --el-menu-active-color: #c4b5fd;
  --el-menu-text-color: var(--text-3);
  --el-menu-hover-text-color: var(--text);
  --el-menu-hover-bg-color: rgba(255,255,255,0.04);
}
.nav-menu :deep(.el-menu-item) {
  color: var(--text-3); border-bottom-color: transparent; font-size: 14px; font-weight: 500;
  transition: color 0.15s ease;
}
.nav-menu :deep(.el-menu-item:hover) { color: var(--text); background: rgba(255,255,255,0.04); }
.nav-menu :deep(.el-menu-item.is-active) {
  color: #c4b5fd; border-bottom: 2px solid var(--accent); background: transparent;
}
.app-main { padding: 28px 32px; max-width: 1440px; margin: 0 auto; width: 100%; }

/* ===== Dark Violet Theme Global Overrides ===== */
.el-card {
  background: linear-gradient(180deg, rgba(255,255,255,0.035), rgba(255,255,255,0.015)) !important;
  border: 1px solid var(--border) !important;
  box-shadow: 0 10px 30px rgba(0,0,0,0.25) !important;
  border-radius: 16px !important; color: var(--text);
  transition: border-color 0.18s ease, box-shadow 0.18s ease, transform 0.18s ease;
}
.el-card:hover {
  border-color: var(--accent-border) !important;
  box-shadow: 0 14px 40px rgba(0,0,0,0.35), 0 0 28px rgba(139,92,246,0.10) !important;
}
.el-card__header { font-size: 15px; font-weight: 600; border-bottom: 1px solid var(--border); padding: 15px 20px; color: var(--text); }
.el-table { font-size: 14px; --el-table-bg-color: transparent; --el-table-tr-bg-color: transparent; --el-table-header-bg-color: rgba(255,255,255,0.03); --el-table-row-hover-bg-color: rgba(139,92,246,0.06); --el-table-border-color: var(--border); --el-table-text-color: var(--text-2); --el-table-header-text-color: var(--text-3); }
.el-table th { font-size: 13px; font-weight: 600; }
.el-table--striped .el-table__body tr.el-table__row--striped td.el-table__cell { background: rgba(255,255,255,0.015); }
.el-button { font-size: 14px; border-radius: 10px; font-weight: 500; transition: all 0.15s ease; }
.el-button--primary {
  background: var(--accent); border-color: var(--accent); color: #fff;
  box-shadow: 0 6px 20px rgba(139,92,246,0.28);
}
.el-button--primary:hover { background: var(--accent-hover); border-color: var(--accent-hover); color: #fff; transform: translateY(-1px); box-shadow: 0 10px 28px rgba(139,92,246,0.38); }
.el-button--default { background: rgba(255,255,255,0.04); border-color: var(--border-strong); color: var(--text-2); }
.el-button--default:hover { background: rgba(255,255,255,0.08); border-color: var(--accent-border); color: var(--text); }
.el-button--danger { background: #dc2626; border-color: #dc2626; }
.el-button--success { background: #16a34a; border-color: #16a34a; }
.el-button.is-link { background: transparent; border: none; box-shadow: none; }
.el-button--primary.is-link { color: #a78bfa; }
.el-button--primary.is-link:hover { color: #c4b5fd; }
.el-button--danger.is-link { color: #f87171; }
.el-button--warning.is-link { color: #fbbf24; }
.el-input__wrapper { border-radius: 10px; background: var(--surface-2) !important; box-shadow: 0 0 0 1px var(--border-strong) inset !important; transition: box-shadow 0.15s ease; }
.el-input__wrapper:hover { box-shadow: 0 0 0 1px rgba(255,255,255,0.24) inset !important; }
.el-input__wrapper.is-focus { box-shadow: 0 0 0 1px var(--accent) inset !important; }
.el-input__inner { font-size: 14px; color: var(--text); }
.el-input__inner::placeholder { color: var(--muted); }
.el-textarea__inner { font-size: 14px; color: var(--text); background: var(--surface-2) !important; box-shadow: 0 0 0 1px var(--border-strong) inset !important; border-radius: 10px; }
.el-textarea__inner:focus { box-shadow: 0 0 0 1px var(--accent) inset !important; }
.el-tag { font-size: 12px; border-radius: 6px; }
.el-checkbox__label { font-size: 14px; color: var(--text-2); }
.el-checkbox__inner { background: var(--surface-2); border-color: var(--border-strong); border-radius: 5px; }
.el-checkbox__input.is-checked .el-checkbox__inner { background: var(--accent); border-color: var(--accent); }
.el-dialog { border-radius: 18px; background: var(--surface); border: 1px solid var(--border); box-shadow: 0 24px 70px rgba(0,0,0,0.5); }
.el-dialog__title { font-size: 16px; font-weight: 600; color: var(--text); }
.el-dialog__headerbtn .el-dialog__close { color: var(--muted); }
.el-form-item__label { font-size: 14px; color: var(--text-3); }
.el-menu-item { font-size: 14px; }
.el-timeline-item__node { transform: scale(1.1); }
.el-timeline-item__timestamp { font-size: 12px; color: var(--muted); }
.el-select .el-input__wrapper { border-radius: 10px; }
.el-select-dropdown { background: var(--surface-2); border: 1px solid var(--border-strong); border-radius: 10px; }
.el-select-dropdown__item { color: var(--text-2); }
.el-select-dropdown__item.hover, .el-select-dropdown__item:hover { background: rgba(139,92,246,0.10); }
.el-select-dropdown__item.selected { color: #c4b5fd; }
.el-radio-button__inner { background: rgba(255,255,255,0.04); border-color: var(--border-strong); color: var(--text-3); border-radius: 0; }
.el-radio-button__original-radio:checked + .el-radio-button__inner { background: var(--accent); border-color: var(--accent); color: #fff; font-weight: 600; }
.el-message-box { border-radius: 16px; background: var(--surface); border: 1px solid var(--border); }
.el-message-box__title { color: var(--text); }
.el-message-box__content { color: var(--text-2); }
.el-empty__description p { color: var(--muted); }
.el-collapse { border-color: var(--border); }
.el-collapse-item__header { background: transparent; color: var(--text-2); border-color: var(--border); }
.el-collapse-item__wrap { background: transparent; border-color: var(--border); }
.el-collapse-item__content { color: var(--text-3); }
.el-tabs__item { color: var(--text-3); }
.el-tabs__item.is-active { color: #c4b5fd; }
.el-tabs__active-bar { background: var(--accent); }
.el-tabs__nav-wrap::after { background: var(--border); }
.el-descriptions { --el-descriptions-item-bordered-label-background: var(--surface-2); }
.el-descriptions__label { color: var(--text-3); }
.el-descriptions__content { color: var(--text); }
.el-descriptions__cell { border-color: var(--border) !important; }
.el-input-number { --el-input-bg-color: var(--surface-2); }
.el-alert { border-radius: 10px; }
.el-alert--error { background: rgba(248,113,113,0.08); border-color: rgba(248,113,113,0.2); }
.el-alert__title { color: #f87171; }
.el-loading-mask { background: rgba(9,10,11,0.8); }
.el-popper.is-light { background: var(--surface-2); border-color: var(--border-strong); color: var(--text); }

/* Tags - dark friendly */
.el-tag--success { background: rgba(52,211,153,0.12); border-color: rgba(52,211,153,0.3); color: #34d399; }
.el-tag--danger { background: rgba(248,113,113,0.12); border-color: rgba(248,113,113,0.3); color: #f87171; }
.el-tag--warning { background: rgba(251,191,36,0.12); border-color: rgba(251,191,36,0.3); color: #fbbf24; }
.el-tag--info { background: rgba(156,163,175,0.1); border-color: rgba(156,163,175,0.25); color: #9ca3af; }
.el-tag--primary { background: var(--accent-soft); border-color: var(--accent-border); color: #c4b5fd; }
.el-tag.el-tag--dark { border: none; }
.el-tag--success.el-tag--dark { background: #16a34a; color: #fff; }
.el-tag--danger.el-tag--dark { background: #dc2626; color: #fff; }
.el-tag--warning.el-tag--dark { background: #d97706; color: #fff; }
.el-tag--info.el-tag--dark { background: #4b5563; color: #fff; }

/* Input Number */
.el-input-number__decrease, .el-input-number__increase { background: rgba(255,255,255,0.04); border-color: var(--border-strong); color: var(--text-2); }
.el-input-number__decrease:hover, .el-input-number__increase:hover { color: #c4b5fd; }
.el-input-number .el-input__wrapper { background: var(--surface-2) !important; }

/* Radio */
.el-radio__inner { background: var(--surface-2); border-color: var(--border-strong); }
.el-radio__input.is-checked .el-radio__inner { background: var(--accent); border-color: var(--accent); }
.el-radio__label { color: var(--text-2); }
.el-radio__input.is-checked + .el-radio__label { color: #c4b5fd; }

/* Dialog body */
.el-dialog__body { color: var(--text-2); background: var(--surface); }
.el-overlay-dialog { background: rgba(0,0,0,0.6); }

/* Descriptions table */
.el-descriptions__body { background: transparent; color: var(--text); }
.el-descriptions__cell { background: transparent !important; border-color: var(--border) !important; }
.el-descriptions__label.el-descriptions__cell { background: var(--surface-2) !important; }

/* Table cells */
.el-table td.el-table__cell, .el-table th.el-table__cell { background: transparent; }
.el-table__body-wrapper { background: transparent; }
.el-table__empty-text { color: var(--muted); }
.el-table__inner-wrapper::before { background: var(--border); }

/* Form */
.el-form-item__content { color: var(--text); }

/* Scrollbar */
.el-scrollbar__bar.is-vertical, .el-scrollbar__bar.is-horizontal { opacity: 0.4; }
.el-scrollbar__thumb { background: #3f3f46; }
.el-scrollbar__thumb:hover { background: #52525b; }

/* Select wrapper (newer EP versions) */
.el-select__wrapper { background: var(--surface-2); box-shadow: 0 0 0 1px var(--border-strong) inset; border-radius: 10px; }
.el-select__wrapper.is-hovering { box-shadow: 0 0 0 1px rgba(255,255,255,0.24) inset; }
.el-select__wrapper.is-focused { box-shadow: 0 0 0 1px var(--accent) inset; }
.el-select__placeholder { color: var(--muted); }
.el-select__selected-item { color: var(--text); }

/* Tabs content */
.el-tabs__content { color: var(--text-2); }
.el-tab-pane { color: var(--text-2); }

/* Timeline */
.el-timeline-item__content { color: var(--text-2); }
.el-timeline-item__node--primary { background: var(--accent); }
.el-timeline-item__node--success { background: #34d399; }
.el-timeline-item__node--danger { background: #f87171; }
.el-timeline-item__node--warning { background: #fbbf24; }
.el-timeline-item__node--info { background: #71717a; }
.el-timeline-item__tail { border-color: var(--border); }

/* Message */
.el-message { background: var(--surface-2); border-color: var(--border-strong); }
.el-message__content { color: var(--text); }
.el-message--success .el-message__icon { color: #34d399; }
.el-message--error .el-message__icon { color: #f87171; }
.el-message--warning .el-message__icon { color: #fbbf24; }
.el-message--info .el-message__icon { color: #9ca3af; }

/* ===== 响应式适配 ===== */
@media (max-width: 1024px) {
  .app-header { padding: 0 16px; }
  .app-main { padding: 18px 16px; }
  .app-subtitle { display: none; }
}
@media (max-width: 768px) {
  html { font-size: 14px; }
  body { font-size: 14px; }
  .app-header {
    flex-wrap: wrap; height: auto; padding: 10px 12px; gap: 8px;
    position: static;
  }
  .header-left { width: 100%; justify-content: center; }
  .app-title { font-size: 16px; }
  .nav-menu {
    width: 100%; justify-content: center;
    --el-menu-item-height: 36px;
  }
  .nav-menu :deep(.el-menu-item) { font-size: 13px; padding: 0 10px; }
  .app-main { padding: 12px; }
  .el-table { font-size: 13px; }
  .el-button { font-size: 13px; }
  .el-card__header { font-size: 14px; padding: 10px 14px !important; }
}
@media (max-width: 480px) {
  .app-title { font-size: 15px; }
  .nav-menu :deep(.el-menu-item) { font-size: 12px; padding: 0 6px; }
  .logo-icon { width: 28px; height: 28px; }
  .logo-icon svg { width: 16px; height: 16px; }
}
</style>
