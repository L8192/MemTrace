<script setup>
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Picture, Search, PriceTag, Setting } from '@element-plus/icons-vue'
import AgentPanel from './components/AgentPanel.vue'
import IndexProgress from './components/IndexProgress.vue'

const route = useRoute()
const router = useRouter()

const menus = [
  { index: '/', label: '相册', icon: Picture, ready: true },
  { index: '/search', label: '搜索', icon: Search, ready: true },
  { index: '/tags', label: '标签', icon: PriceTag, ready: true },
  { index: '/settings', label: '设置', icon: Setting, ready: true },
]

function handleSelect(index) {
  const menu = menus.find((m) => m.index === index)
  if (menu?.ready) {
    router.push(index)
  } else {
    ElMessage.info('该功能开发中，敬请期待')
  }
}
</script>

<template>
  <el-container class="app-layout">
    <el-aside width="200px" class="app-aside">
      <div class="app-logo">
        <el-icon :size="24" color="#409eff"><Picture /></el-icon>
        <span class="app-logo__title">搜忆迹</span>
      </div>
      <el-menu
        :default-active="route.path"
        class="app-menu"
        @select="handleSelect"
      >
        <el-menu-item v-for="menu in menus" :key="menu.index" :index="menu.index">
          <el-icon><component :is="menu.icon" /></el-icon>
          <span>{{ menu.label }}</span>
        </el-menu-item>
      </el-menu>
      <!-- 左下角：后台图像索引 / OCR 进度（无任务时自动隐藏） -->
      <IndexProgress />
    </el-aside>

    <el-main class="app-main">
      <!-- keep-alive 缓存页面状态：搜索词/结果、标签选中、分页页码在切页后保留 -->
      <router-view v-slot="{ Component }">
        <keep-alive>
          <component :is="Component" />
        </keep-alive>
      </router-view>
    </el-main>

    <!-- AI 助手停靠面板（占位右侧空间）+ 悬浮球开关 -->
    <AgentPanel />
  </el-container>
</template>

<style scoped>
.app-layout {
  height: 100%;
}

.app-aside {
  display: flex;
  flex-direction: column;
  background-color: #fff;
  border-right: 1px solid #e4e7ed;
}

.app-logo {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 56px;
  padding: 0 20px;
  border-bottom: 1px solid #f0f2f5;
}

.app-logo__title {
  font-size: 16px;
  font-weight: 600;
  color: #303133;
}

.app-menu {
  border-right: none;
  flex: 1;
}

.app-main {
  padding: 20px;
  overflow-y: auto;
}
</style>
