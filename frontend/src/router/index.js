import { createRouter, createWebHashHistory } from 'vue-router'

// hash 模式：URL 形如 /#/，方便后续 Electron 打包（file:// 协议下无需服务端配合）
const routes = [
  {
    path: '/',
    name: 'photo-grid',
    component: () => import('../views/PhotoGrid.vue'),
  },
  {
    path: '/search',
    name: 'search',
    component: () => import('../views/Search.vue'),
  },
  {
    path: '/tags',
    name: 'tags',
    component: () => import('../views/Tags.vue'),
  },
  {
    path: '/settings',
    name: 'settings',
    component: () => import('../views/Settings.vue'),
  },
]

const router = createRouter({
  history: createWebHashHistory(),
  routes,
})

export default router
