<script setup>
import { ref, computed, watch, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Search as SearchIcon, PictureFilled } from '@element-plus/icons-vue'
import { searchByText, searchByImage, searchByOcr } from '../api/search'
import { listTags } from '../api/tag'
import { deletePhotos, unscanPhotos } from '../api/photo'
import { textSearchThreshold } from '../utils/searchPrefs'
import PhotoCard from '../components/PhotoCard.vue'

const topK = ref(20)

// 图-图相似度整体高于文-图，故图片档位数值更大，文字/图片各用一套映射
const TEXT_LEVELS = { high: 0.42, mid: 0.39, low: 0.36 }
const IMAGE_LEVELS = { high: 0.8, mid: 0.69, low: 0.64 }
const activeTab = ref('text')

const textLevel = ref('mid')
const imageLevel = ref('mid')
const textThreshold = computed(() => TEXT_LEVELS[textLevel.value])
const imageThreshold = computed(() => IMAGE_LEVELS[imageLevel.value])

// 同步到共享偏好，Agent 搜索工具沿用同一阈值
watch(textThreshold, (v) => { textSearchThreshold.value = v }, { immediate: true })

const query = ref('')
const textSearching = ref(false)
const textResult = ref(null)

const allTags = ref([])
const selectedTags = ref([])

const matchedTags = computed(() => {
  const q = query.value.trim().toLowerCase()
  if (!q) return []
  return allTags.value.filter((t) => q.includes(t.name.toLowerCase()))
})

function isTagSelected(tag) {
  return selectedTags.value.some((t) => t.id === tag.id)
}

function toggleTag(tag) {
  const idx = selectedTags.value.findIndex((t) => t.id === tag.id)
  if (idx >= 0) {
    selectedTags.value.splice(idx, 1)
  } else {
    selectedTags.value.push(tag)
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
    if (textResult.value?.photos) {
      textResult.value.photos = textResult.value.photos.filter((p) => p.id !== photo.id)
    }
    imageResults.value = imageResults.value.filter((p) => p.id !== photo.id)
    ocrResults.value = ocrResults.value.filter((p) => p.id !== photo.id)
  } catch (err) {
    console.error('删除图片失败:', err)
    ElMessage.error('删除图片失败')
  }
}

const selectMode = ref(false)
const selectedPhotoIds = ref([])
const batchOperating = ref(false)

const currentPagePhotos = computed(() => {
  if (activeTab.value === 'text') return textPagedPhotos.value
  if (activeTab.value === 'image') return imagePagedPhotos.value
  return ocrPagedPhotos.value
})

const allSelected = computed(() =>
  currentPagePhotos.value.length > 0 &&
  currentPagePhotos.value.every((p) => selectedPhotoIds.value.includes(p.id))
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
  const pageIds = currentPagePhotos.value.map((p) => p.id)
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
    const idSet = new Set(ids)
    if (textResult.value?.photos) {
      textResult.value.photos = textResult.value.photos.filter((p) => !idSet.has(p.id))
    }
    imageResults.value = imageResults.value.filter((p) => !idSet.has(p.id))
    ocrResults.value = ocrResults.value.filter((p) => !idSet.has(p.id))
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
    const idSet = new Set(ids)
    if (textResult.value?.photos) {
      textResult.value.photos = textResult.value.photos.filter((p) => !idSet.has(p.id))
    }
    imageResults.value = imageResults.value.filter((p) => !idSet.has(p.id))
    ocrResults.value = ocrResults.value.filter((p) => !idSet.has(p.id))
  } catch (err) {
    console.error('取消扫描失败:', err)
    ElMessage.error('取消扫描失败')
  } finally {
    batchOperating.value = false
  }
}

function handlePhotoRenamed({ id, fileName }) {
  const patch = (p) => {
    if (p.id === id) p.fileName = fileName
  }
  textResult.value?.photos?.forEach(patch)
  imageResults.value.forEach(patch)
  ocrResults.value.forEach(patch)
}

onMounted(async () => {
  try {
    allTags.value = (await listTags()) ?? []
  } catch (err) {
    console.error('加载标签失败:', err)
  }
})

async function handleTextSearch() {
  const q = query.value.trim()
  if (!q) {
    ElMessage.warning('请输入搜索内容')
    return
  }
  textSearching.value = true
  try {
    // 带标签走混合搜索（命中标签加权），否则为纯向量搜索
    const tagIds = selectedTags.value.map((t) => t.id)
    textResult.value = await searchByText(q, topK.value, textThreshold.value, tagIds)
    textPage.value = 1
  } catch (err) {
    console.error('文字搜索失败:', err)
    ElMessage.error('搜索失败，请确认后端与 CLIP 服务已启动')
  } finally {
    textSearching.value = false
  }
}

const route = useRoute()
const router = useRouter()

// Agent 跳转 /search?q=xxx&auto=1[&tagIds=1,3] 后自动搜索；用 replace 清掉参数，
// 避免刷新重复搜索，同时保证同一参数二次跳转仍能触发
watch(
  () => route.query,
  async (q) => {
    if (route.path !== '/search') return
    if (q.auto === '1' && q.q) {
      activeTab.value = 'text'
      query.value = String(q.q)
      if (q.tagIds) {
        const ids = String(q.tagIds)
          .split(',')
          .map((s) => Number(s.trim()))
          .filter((n) => Number.isFinite(n))
        if (!allTags.value.length) {
          try {
            allTags.value = (await listTags()) ?? []
          } catch (err) {
            console.error('加载标签失败:', err)
          }
        }
        selectedTags.value = allTags.value.filter((t) => ids.includes(t.id))
      } else {
        selectedTags.value = []
      }
      handleTextSearch()
      router.replace({ path: '/search' })
    }
  },
  { immediate: true }
)

const queryFile = ref(null)
const queryPreview = ref('')
const imageSearching = ref(false)
const imageSearched = ref(false)
const imageResults = ref([])

function handleFileChange(uploadFile) {
  const raw = uploadFile.raw
  if (!raw) return
  queryFile.value = raw
  queryPreview.value = URL.createObjectURL(raw)
  handleImageSearch()
}

async function handleImageSearch() {
  if (!queryFile.value) return
  imageSearching.value = true
  try {
    imageResults.value = await searchByImage(
      queryFile.value,
      topK.value,
      imageThreshold.value
    )
    imageSearched.value = true
    imagePage.value = 1
  } catch (err) {
    console.error('图片搜索失败:', err)
    ElMessage.error('搜索失败，请确认后端与 CLIP 服务已启动')
  } finally {
    imageSearching.value = false
  }
}

const ocrKeyword = ref('')
const ocrSearching = ref(false)
const ocrSearched = ref(false)
const ocrResults = ref([])
const ocrPage = ref(1)

async function handleOcrSearch() {
  const keyword = ocrKeyword.value.trim()
  if (!keyword) {
    ElMessage.warning('请输入要查找的文字')
    return
  }
  ocrSearching.value = true
  try {
    const res = await searchByOcr(keyword, 1, topK.value)
    ocrResults.value = res?.records ?? []
    ocrSearched.value = true
    ocrPage.value = 1
  } catch (err) {
    console.error('搜图文失败:', err)
    ElMessage.error('搜索失败，请确认后端服务已启动')
  } finally {
    ocrSearching.value = false
  }
}

// 结果一次取回后在内存中前端分页，总量由 topK 决定
const textPage = ref(1)
const imagePage = ref(1)
const resultPageSize = 20

const textResultTotal = computed(() => textResult.value?.photos.length ?? 0)
const textPagedPhotos = computed(() => {
  const list = textResult.value?.photos ?? []
  const start = (textPage.value - 1) * resultPageSize
  return list.slice(start, start + resultPageSize)
})
const imagePagedPhotos = computed(() => {
  const start = (imagePage.value - 1) * resultPageSize
  return imageResults.value.slice(start, start + resultPageSize)
})
const ocrPagedPhotos = computed(() => {
  const start = (ocrPage.value - 1) * resultPageSize
  return ocrResults.value.slice(start, start + resultPageSize)
})
</script>

<template>
  <div class="search-page">
    <h2 class="search-page__title">搜索</h2>

    <div class="search-controls">
      <div class="search-controls__item">
        <span class="search-controls__label">返回数量</span>
        <el-input-number
          v-model="topK"
          :min="5"
          :max="100"
          :step="5"
          :step-strictly="true"
        />
      </div>
      <!-- 搜图文按文字模糊匹配，不涉及相似度，故隐藏阈值控件 -->
      <div v-if="activeTab !== 'ocr'" class="search-controls__item">
        <span class="search-controls__label">相似度阈值</span>
        <el-radio-group v-if="activeTab === 'text'" v-model="textLevel">
          <el-radio-button value="high">高</el-radio-button>
          <el-radio-button value="mid">中</el-radio-button>
          <el-radio-button value="low">低</el-radio-button>
        </el-radio-group>
        <el-radio-group v-else v-model="imageLevel">
          <el-radio-button value="high">高</el-radio-button>
          <el-radio-button value="mid">中</el-radio-button>
          <el-radio-button value="low">低</el-radio-button>
        </el-radio-group>
        <span class="search-controls__hint">
          当前 {{ activeTab === 'text' ? textThreshold : imageThreshold }}
        </span>
      </div>
      <el-button
        v-if="currentPagePhotos.length > 0"
        class="search-controls__select"
        size="small"
        @click="toggleSelectMode"
      >{{ selectMode ? '退出多选' : '选择多张图片' }}</el-button>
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

    <el-tabs v-model="activeTab" class="search-tabs">
      <el-tab-pane label="文字搜索" name="text">
        <div class="text-search-bar">
          <el-input
            v-model="query"
            class="text-search-bar__input"
            placeholder="描述想找的照片，如：海边日落、金毛犬"
            clearable
            @keyup.enter="handleTextSearch"
          >
            <template #prefix>
              <el-icon><SearchIcon /></el-icon>
            </template>
          </el-input>
          <el-button
            type="primary"
            :icon="SearchIcon"
            :loading="textSearching"
            @click="handleTextSearch"
          >搜索</el-button>
        </div>

        <div v-if="matchedTags.length" class="tag-hits">
          <span class="tag-hits__label">命中标签</span>
          <button
            v-for="tag in matchedTags"
            :key="tag.id"
            type="button"
            class="tag-chip"
            :class="{ 'tag-chip--active': isTagSelected(tag) }"
            @click="toggleTag(tag)"
          >{{ tag.name }}</button>
          <span class="tag-hits__hint">点击设为搜索条件</span>
        </div>

        <el-alert
          v-if="textResult?.suggestAgent"
          class="search-alert"
          type="warning"
          :closable="false"
          show-icon
          title="没有找到足够匹配的图片，或结果可能不准确。建议使用 Agent 精细搜索。"
        />

        <template v-if="textResult">
          <p class="search-result__summary">
            找到 {{ textResult.photos.length }} 张图片<template v-if="!selectedTags.length">，最高相似度
              {{ Number(textResult.topSimilarity ?? 0).toFixed(2) }}</template>
          </p>
          <div v-loading="textSearching">
            <el-empty
              v-if="!textSearching && textResult.photos.length === 0"
              description="没有匹配的图片，试试降低相似度阈值"
            />
            <div v-else class="photo-grid">
              <PhotoCard
                v-for="photo in textPagedPhotos"
                :key="photo.id"
                :photo="photo"
                :selectable="selectMode"
                :selected="selectedPhotoIds.includes(photo.id)"
                :preview-list="textResult.photos"
                @select="toggleSelectPhoto"
                @delete="handleDeletePhoto"
                @renamed="handlePhotoRenamed"
              />
            </div>
          </div>
          <div v-if="textResultTotal > resultPageSize" class="search-page__footer">
            <el-pagination
              v-model:current-page="textPage"
              :page-size="resultPageSize"
              :total="textResultTotal"
              layout="total, prev, pager, next"
              background
            />
          </div>
        </template>
        <el-empty v-else-if="!textSearching" description="输入描述开始搜索" />
      </el-tab-pane>

      <el-tab-pane label="图片搜索" name="image">
        <el-upload
          class="image-uploader"
          drag
          accept="image/*"
          :auto-upload="false"
          :show-file-list="false"
          :on-change="handleFileChange"
        >
          <div v-if="queryPreview" class="image-uploader__preview">
            <img :src="queryPreview" alt="查询图片" />
            <span class="image-uploader__name">{{ queryFile.name }}</span>
            <span class="image-uploader__tip">点击或拖入图片可重新搜索</span>
          </div>
          <div v-else class="image-uploader__empty">
            <el-icon :size="40" class="image-uploader__icon"><PictureFilled /></el-icon>
            <div class="el-upload__text">拖拽图片到这里，或<em>点击上传</em></div>
            <div class="image-uploader__tip">上传后自动搜索相似图片</div>
          </div>
        </el-upload>

        <template v-if="imageSearching || imageSearched">
          <p class="search-result__summary">找到 {{ imageResults.length }} 张图片</p>
          <div v-loading="imageSearching">
            <el-empty
              v-if="!imageSearching && imageResults.length === 0"
              description="没有找到相似的图片，试试降低相似度阈值或换一张图"
            />
            <div v-else class="photo-grid">
              <PhotoCard
                v-for="photo in imagePagedPhotos"
                :key="photo.id"
                :photo="photo"
                :selectable="selectMode"
                :selected="selectedPhotoIds.includes(photo.id)"
                :preview-list="imageResults"
                @select="toggleSelectPhoto"
                @delete="handleDeletePhoto"
                @renamed="handlePhotoRenamed"
              />
            </div>
          </div>
          <div v-if="imageResults.length > resultPageSize" class="search-page__footer">
            <el-pagination
              v-model:current-page="imagePage"
              :page-size="resultPageSize"
              :total="imageResults.length"
              layout="total, prev, pager, next"
              background
            />
          </div>
        </template>
      </el-tab-pane>

      <el-tab-pane label="搜图文" name="ocr">
        <div class="text-search-bar">
          <el-input
            v-model="ocrKeyword"
            class="text-search-bar__input"
            placeholder="输入图片中的文字，如：发票编号、年度报销单据"
            clearable
            @keyup.enter="handleOcrSearch"
          >
            <template #prefix>
              <el-icon><SearchIcon /></el-icon>
            </template>
          </el-input>
          <el-button
            type="primary"
            :icon="SearchIcon"
            :loading="ocrSearching"
            @click="handleOcrSearch"
          >搜索</el-button>
        </div>

        <template v-if="ocrSearching || ocrSearched">
          <p class="search-result__summary">找到 {{ ocrResults.length }} 张图片</p>
          <div v-loading="ocrSearching">
            <el-empty
              v-if="!ocrSearching && ocrResults.length === 0"
              description="没有包含该文字的图片，换个关键词试试"
            />
            <div v-else class="photo-grid">
              <PhotoCard
                v-for="photo in ocrPagedPhotos"
                :key="photo.id"
                :photo="photo"
                :selectable="selectMode"
                :selected="selectedPhotoIds.includes(photo.id)"
                :preview-list="ocrResults"
                @select="toggleSelectPhoto"
                @delete="handleDeletePhoto"
                @renamed="handlePhotoRenamed"
              />
            </div>
          </div>
          <div v-if="ocrResults.length > resultPageSize" class="search-page__footer">
            <el-pagination
              v-model:current-page="ocrPage"
              :page-size="resultPageSize"
              :total="ocrResults.length"
              layout="total, prev, pager, next"
              background
            />
          </div>
        </template>
        <el-empty
          v-else-if="!ocrSearching"
          description="输入图片中的文字开始搜索（仅扫描后新入库的图片有 OCR 文字）"
        />
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<style scoped>
.search-page__title {
  margin: 0 0 16px;
  font-size: 20px;
  font-weight: 600;
  color: #303133;
}

.search-controls {
  display: flex;
  align-items: center;
  gap: 32px;
  flex-wrap: wrap;
  padding: 14px 16px;
  margin-bottom: 4px;
  background: #fff;
  border: 1px solid #ebeef5;
  border-radius: 8px;
}

.search-controls__item {
  display: flex;
  align-items: center;
  gap: 10px;
}

.search-controls__label {
  font-size: 14px;
  color: #606266;
}

.search-controls__hint {
  font-size: 12px;
  color: #909399;
}

.search-controls__select {
  margin-left: auto;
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

.text-search-bar {
  display: flex;
  gap: 12px;
  margin-bottom: 16px;
}

.text-search-bar__input {
  max-width: 520px;
}

.tag-hits {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin: -4px 0 14px;
}

.tag-hits__label {
  font-size: 12px;
  color: #909399;
  flex-shrink: 0;
}

/* 自绘标签片，不依赖组件库事件 */
.tag-chip {
  padding: 3px 10px;
  font-size: 12px;
  line-height: 18px;
  border-radius: 4px;
  border: 1px solid #dcdfe6;
  background: #fff;
  color: #606266;
  cursor: pointer;
  user-select: none;
  transition: all 0.15s;
}

.tag-chip:hover {
  border-color: #409eff;
  color: #409eff;
}

.tag-chip--active,
.tag-chip--active:hover {
  background: #409eff;
  border-color: #409eff;
  color: #fff;
}

.tag-hits__hint {
  font-size: 12px;
  color: #c0c4cc;
}

.search-alert {
  margin-bottom: 16px;
}

.search-result__summary {
  margin: 0 0 12px;
  font-size: 13px;
  color: #909399;
}

.search-page__footer {
  display: flex;
  justify-content: center;
  margin-top: 20px;
}

.image-uploader {
  margin-bottom: 16px;
}

.image-uploader :deep(.el-upload-dragger) {
  padding: 20px;
}

.image-uploader__empty {
  padding: 24px 0;
}

.image-uploader__icon {
  color: #c0c4cc;
  margin-bottom: 8px;
}

.image-uploader__preview {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
}

.image-uploader__preview img {
  max-width: 220px;
  max-height: 160px;
  object-fit: contain;
  border-radius: 6px;
}

.image-uploader__name {
  font-size: 13px;
  color: #606266;
  max-width: 300px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.image-uploader__tip {
  font-size: 12px;
  color: #c0c4cc;
}

.photo-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(160px, 1fr));
  gap: 12px;
}
</style>
