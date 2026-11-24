<script setup>
import { ref, computed, onActivated } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  Folder,
  FolderOpened,
  Search as SearchIcon,
  Delete,
} from '@element-plus/icons-vue'
import { getPhotos, scanAndList, cleanMissing, deletePhotos, unscanPhotos } from '../api/photo'
import { chooseFolder } from '../utils/platform'
import PhotoCard from '../components/PhotoCard.vue'

const photos = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(20)
const loading = ref(false)

const mode = ref('all')

const sort = ref('takenAt')

const recentDays = ref(null)
const recentOptions = [
  { label: '全部', value: null },
  { label: '最近 1 天', value: 1 },
  { label: '最近 7 天', value: 7 },
  { label: '最近 30 天', value: 30 },
]

const folderPath = ref('')
const scanning = ref(false)
const useOcr = ref(true)

const cleaning = ref(false)

const selectMode = ref(false)
const selectedPhotoIds = ref([])
const batchOperating = ref(false)

const allSelected = computed(() =>
  photos.value.length > 0 && photos.value.every((p) => selectedPhotoIds.value.includes(p.id))
)

function toggleSelectPhoto(photo) {
  const idx = selectedPhotoIds.value.indexOf(photo.id)
  if (idx >= 0) {
    selectedPhotoIds.value.splice(idx, 1)
  } else {
    selectedPhotoIds.value.push(photo.id)
  }
}

function toggleSelectAll() {
  const pageIds = photos.value.map((p) => p.id)
  if (allSelected.value) {
    // 全选/取消只作用于当前页，其它页已选不受影响
    selectedPhotoIds.value = selectedPhotoIds.value.filter((id) => !pageIds.includes(id))
  } else {
    const merged = [...selectedPhotoIds.value]
    pageIds.forEach((id) => {
      if (!merged.includes(id)) merged.push(id)
    })
    selectedPhotoIds.value = merged
  }
}

function exitSelectMode() {
  selectMode.value = false
  selectedPhotoIds.value = []
}

function toggleSelectMode() {
  if (selectMode.value) {
    exitSelectMode()
  } else {
    selectMode.value = true
  }
}

async function handleBatchDelete() {
  const ids = [...selectedPhotoIds.value]
  if (ids.length === 0) return
  try {
    await ElMessageBox.confirm(
      `确认删除选中的 ${ids.length} 张图片？磁盘文件与标签关系将一并删除，不可恢复。`,
      '确认批量删除',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  batchOperating.value = true
  try {
    const res = await deletePhotos(ids)
    const deleted = Number(res?.deletedCount ?? 0)
    const failed = (res?.failed ?? []).length
    if (failed > 0) {
      ElMessage.warning(`成功删除 ${deleted} 张，${failed} 张失败`)
    } else {
      ElMessage.success(`已删除 ${deleted} 张图片`)
    }
    exitSelectMode()
    if (photos.value.length === ids.length && page.value > 1) {
      page.value -= 1
    }
    await fetchPhotos()
  } catch (err) {
    console.error('批量删除失败:', err)
    ElMessage.error('批量删除失败')
  } finally {
    batchOperating.value = false
  }
}

async function handleBatchUnscan() {
  const ids = [...selectedPhotoIds.value]
  if (ids.length === 0) return
  try {
    await ElMessageBox.confirm(
      `确认将选中的 ${ids.length} 张图片移出图库？磁盘文件会保留，但相册与搜索都不再显示。`,
      '确认取消扫描',
      { confirmButtonText: '取消扫描', cancelButtonText: '返回', type: 'warning' }
    )
  } catch {
    return
  }
  batchOperating.value = true
  try {
    const res = await unscanPhotos(ids)
    const count = Number(res?.unscanCount ?? 0)
    const failed = (res?.failed ?? []).length
    if (failed > 0) {
      ElMessage.warning(`已取消扫描 ${count} 张，${failed} 张失败`)
    } else {
      ElMessage.success(`已取消扫描 ${count} 张图片`)
    }
    exitSelectMode()
    if (photos.value.length === ids.length && page.value > 1) {
      page.value -= 1
    }
    await fetchPhotos()
  } catch (err) {
    console.error('取消扫描失败:', err)
    ElMessage.error('取消扫描失败')
  } finally {
    batchOperating.value = false
  }
}

async function handleDeletePhoto(photo) {
  try {
    await ElMessageBox.confirm(
      `确认删除图片「${photo.fileName}」？磁盘文件与标签关系将一并删除，不可恢复。`,
      '确认删除',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await deletePhotos([photo.id])
    ElMessage.success('图片已删除')
    if (photos.value.length === 1 && page.value > 1) {
      page.value -= 1
    }
    await fetchPhotos()
  } catch (err) {
    console.error('删除图片失败:', err)
    ElMessage.error('删除图片失败')
  }
}

const pageSizes = [20, 40, 60, 100]

async function fetchPhotos() {
  loading.value = true
  try {
    // 后端返回 MyBatis-Plus 分页结构：{ records, total, size, current, pages }
    const res =
      mode.value === 'scan'
        ? await scanAndList(folderPath.value.trim(), page.value, size.value, useOcr.value)
        : await getPhotos(page.value, size.value, sort.value, recentDays.value)
    photos.value = res.records ?? []
    total.value = Number(res.total ?? 0)
    return res
  } catch (err) {
    console.error('加载照片失败:', err)
    if (mode.value === 'scan') {
      if (err.response) {
        // 后端 scanFolder 对不存在的路径抛 RuntimeException，前端表现为 500
        ElMessage.warning('文件夹不存在或无法访问，请检查路径是否正确')
      } else {
        ElMessage.error('扫描失败，请确认后端服务已启动')
      }
    } else {
      ElMessage.error('加载照片失败，请确认后端服务已启动')
    }
  } finally {
    loading.value = false
  }
}

async function handleCleanMissing() {
  cleaning.value = true
  try {
    const msg = await cleanMissing()
    ElMessage.success(msg)
    await fetchPhotos()
  } catch (err) {
    console.error('清理失败:', err)
    ElMessage.error('清理失败，请确认后端服务已启动')
  } finally {
    cleaning.value = false
  }
}

async function handleChooseFolder() {
  const path = await chooseFolder()
  if (path) folderPath.value = path
}

function handleScan() {
  if (!folderPath.value.trim()) {
    ElMessage.warning('请先输入或选择文件夹路径')
    return
  }
  scanning.value = true
  mode.value = 'scan'
  page.value = 1
  fetchPhotos()
    .then((res) => {
      if (res?.message) ElMessage.success(res.message)
    })
    .finally(() => {
      scanning.value = false
    })
}

function backToAll() {
  mode.value = 'all'
  page.value = 1
  fetchPhotos()
}

function handleSizeChange(val) {
  size.value = val
  page.value = 1
  fetchPhotos()
}

function handleCurrentChange(val) {
  page.value = val
  fetchPhotos()
}

function handleSortChange() {
  page.value = 1
  fetchPhotos()
}

function handleRecentChange() {
  page.value = 1
  fetchPhotos()
}

// keep-alive 下首次挂载和每次切回都会触发：保留页码与浏览模式，只刷新列表
onActivated(() => {
  // 设置页重置过数据库：退出扫描模式，否则会按原文件夹重新扫描、把刚删掉的图片再导入
  if (sessionStorage.getItem('memtrace:dataReset') === '1') {
    sessionStorage.removeItem('memtrace:dataReset')
    mode.value = 'all'
    folderPath.value = ''
    page.value = 1
    exitSelectMode()
  }
  fetchPhotos()
})
</script>

<template>
  <div class="photo-grid-page">
    <div class="scan-bar">
      <el-input
        v-model="folderPath"
        class="scan-bar__input"
        placeholder="输入照片文件夹绝对路径，如 D:/MyProject/TestImage"
        clearable
        @keyup.enter="handleScan"
      >
        <template #prefix>
          <el-icon><Folder /></el-icon>
        </template>
      </el-input>
      <el-button :icon="FolderOpened" @click="handleChooseFolder">选择文件夹</el-button>
      <el-tooltip
        placement="bottom"
        content="开启后会在扫描时识别图片中的文字（截图、文档、路牌等），识别结果可用于文字搜索；关闭则不识别文字，扫描更快，但也搜不到图里的文字。"
      >
        <el-switch
          v-model="useOcr"
          active-text="使用 OCR 识别"
          :disabled="scanning"
        />
      </el-tooltip>
      <el-button
        type="primary"
        :icon="SearchIcon"
        :loading="scanning"
        @click="handleScan"
      >扫描并查看</el-button>
    </div>

    <div v-if="mode === 'all'" class="filter-bar">
      <div class="filter-bar__item">
        <span class="filter-bar__label">排序</span>
        <el-radio-group v-model="sort" size="small" @change="handleSortChange">
          <el-radio-button value="takenAt">拍摄时间</el-radio-button>
          <el-radio-button value="importTime">导入时间</el-radio-button>
        </el-radio-group>
      </div>
      <div class="filter-bar__item">
        <span class="filter-bar__label">导入时间</span>
        <el-select
          v-model="recentDays"
          size="small"
          style="width: 130px"
          @change="handleRecentChange"
        >
          <el-option
            v-for="opt in recentOptions"
            :key="opt.label"
            :label="opt.label"
            :value="opt.value"
          />
        </el-select>
      </div>
    </div>

    <div class="photo-grid-page__header">
      <h2 class="photo-grid-page__title">相册</h2>
      <span class="photo-grid-page__count">共 {{ total }} 张照片</span>
      <el-tag v-if="mode === 'scan'" size="small" type="success" closable @close="backToAll">
        仅显示扫描文件夹
      </el-tag>
      <div class="photo-grid-page__actions">
        <el-button
          v-if="photos.length > 0"
          size="small"
          @click="toggleSelectMode"
        >{{ selectMode ? '退出多选' : '选择多张图片' }}</el-button>
        <el-button
          type="warning"
          plain
          size="small"
          :icon="Delete"
          :loading="cleaning"
          @click="handleCleanMissing"
        >清理失效照片</el-button>
      </div>
    </div>

    <div v-if="selectMode" class="select-bar">
      <el-checkbox :model-value="allSelected" @change="toggleSelectAll">全选本页</el-checkbox>
      <span class="select-bar__count">已选 {{ selectedPhotoIds.length }} 张</span>
      <el-button
        size="small"
        type="warning"
        plain
        :loading="batchOperating"
        :disabled="selectedPhotoIds.length === 0"
        @click="handleBatchUnscan"
      >取消扫描</el-button>
      <el-button
        size="small"
        type="danger"
        plain
        :loading="batchOperating"
        :disabled="selectedPhotoIds.length === 0"
        @click="handleBatchDelete"
      >批量删除</el-button>
    </div>

    <div v-loading="loading">
      <el-empty
        v-if="!loading && photos.length === 0"
        description="暂无照片，可输入文件夹路径后点击「扫描并查看」"
      />

      <div v-else class="photo-grid">
        <PhotoCard
          v-for="photo in photos"
          :key="photo.id"
          :photo="photo"
          :selectable="selectMode"
          :selected="selectedPhotoIds.includes(photo.id)"
          :preview-list="photos"
          @select="toggleSelectPhoto"
          @delete="handleDeletePhoto"
          @renamed="fetchPhotos"
        />
      </div>
    </div>

    <div class="photo-grid-page__footer">
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="size"
        :total="total"
        :page-sizes="pageSizes"
        layout="total, sizes, prev, pager, next, jumper"
        background
        @size-change="handleSizeChange"
        @current-change="handleCurrentChange"
      />
    </div>
  </div>
</template>

<style scoped>
.scan-bar {
  display: flex;
  gap: 12px;
  padding: 16px;
  margin-bottom: 16px;
  background: #fff;
  border-radius: 8px;
  border: 1px solid #ebeef5;
}

.scan-bar__input {
  max-width: 480px;
}

.filter-bar {
  display: flex;
  align-items: center;
  gap: 20px;
  padding: 10px 16px;
  margin-bottom: 12px;
  background: #fff;
  border-radius: 8px;
  border: 1px solid #ebeef5;
}

.filter-bar__item {
  display: flex;
  align-items: center;
  gap: 8px;
}

.filter-bar__label {
  font-size: 13px;
  color: #606266;
}

.photo-grid-page__header {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 16px;
}

.photo-grid-page__title {
  font-size: 20px;
  font-weight: 600;
  color: #303133;
}

.photo-grid-page__count {
  font-size: 13px;
  color: #909399;
}

.photo-grid-page__actions {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 8px;
}

.select-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 16px;
  margin-bottom: 12px;
  background: #ecf5ff;
  border: 1px solid #d9ecff;
  border-radius: 8px;
}

.select-bar__count {
  font-size: 13px;
  font-weight: 600;
  color: #409eff;
}

.photo-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(160px, 1fr));
  gap: 12px;
}

.photo-grid-page__footer {
  display: flex;
  justify-content: center;
  margin-top: 20px;
  padding-bottom: 8px;
}
</style>
