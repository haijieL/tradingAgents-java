import { createRouter, createWebHistory } from 'vue-router'

const routes = [
  {
    path: '/',
    name: 'Analysis',
    component: () => import('../views/AnalysisView.vue')
  },
  {
    path: '/market',
    name: 'MarketData',
    component: () => import('../views/MarketDataView.vue')
  },
  {
    path: '/trading',
    name: 'PaperTrading',
    component: () => import('../views/PaperTradingView.vue')
  },
  {
    path: '/reports',
    name: 'Reports',
    component: () => import('../views/ReportsView.vue')
  },
  {
    path: '/pipeline',
    name: 'Pipeline',
    component: () => import('../views/PipelineView.vue')
  },
  {
    path: '/memories',
    name: 'Memories',
    component: () => import('../views/MemoryView.vue')
  },
  {
    path: '/chat',
    name: 'Chat',
    component: () => import('../views/ChatView.vue')
  },
  {
    path: '/settings',
    name: 'Settings',
    component: () => import('../views/SettingsView.vue')
  },
  {
    path: '/:pathMatch(.*)*',
    redirect: '/'
  }
]

export default createRouter({
  history: createWebHistory(),
  routes
})
