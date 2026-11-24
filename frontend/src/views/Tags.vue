<script setup>
import { ref, computed, onActivated } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, FolderAdd, Search } from '@element-plus/icons-vue'
import {
  listTags,
  createTag,
  batchAddTag,
  removeTagFromPhoto,
  removeTagFromPhotos,
  deleteTag,
  searchByTags,
} from '../api/tag'
import { deletePhotos, unscanPhotos } from '../api/photo'
import PhotoCard from '../components/PhotoCard.vue'
import PhotoPickerDialog from '../components/PhotoPickerDialog.vue'

const tags = ref([])
const tagsLoading = ref(false)

const selectedTags = ref([])

const newTagName = ref('')
const creating = ref(false)

const photos = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(20)
const loading = ref(false)

const pickerVisible = ref(false)
const batchTagging = ref(false)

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

async function handleBatchRemoveTag() {
  const ids = [...selectedPhotoIds.value]
  if (ids.length === 0) return
  batchOperating.value = true
  try {
    for (const tag of selectedTags.value) {
      await removeTagFromPhotos(tag.id, ids)
    }
    ElMessage.success(`已为 ${ids.length} 张图片移除标签`)
    exitSelectMode()
    await Promise.all([fetchTags(), fetchPhotosByTag()])
  } catch (err) {
    console.error('批量移除标签失败:', err)
    ElMessage.error('批量移除标签失败')
  } finally {
    batchOperating.value = false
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
    await Promise.all([fetchTags(), fetchPhotosByTag()])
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
    await Promise.all([fetchTags(), fetchPhotosByTag()])
  } catch (err) {
    console.error('取消扫描失败:', err)
    ElMessage.error('取消扫描失败')
  } finally {
    batchOperating.value = false
  }
}

// 默认折叠为前 12 个，搜索时展示全部匹配项
const tagKeyword = ref('')
const tagsExpanded = ref(false)
const TAG_COLLAPSED_LIMIT = 12

const filteredTags = computed(() => {
  const kw = tagKeyword.value.trim().toLowerCase()
  if (!kw) return tags.value
  return tags.value.filter((t) => t.name.toLowerCase().includes(kw))
})

const visibleTags = computed(() => {
  if (tagKeyword.value.trim() || tagsExpanded.value) return filteredTags.value
  return filteredTags.value.slice(0, TAG_COLLAPSED_LIMIT)
})

const hiddenTagCount = computed(
  () => filteredTags.value.length - visibleTags.value.length
)

const selectedIds = computed(() => new Set(selectedTags.value.map((t) => t.id)))

const pageSizes = [20, 40, 60, 100]

async function fetchTags() {
  tagsLoading.value = true
  try {
    // 后端一次返回每个标签的照片数，前端无需逐个标签发请求
    const list = await listTags()
    tags.value = (list ?? []).map((t) => ({ ...t, count: Number(t.count ?? 0) }))
  } catch (err) {
    console.error('加载标签失败:', err)
    ElMessage.error('加载标签失败，请确认后端服务已启动')
  } finally {
    tagsLoading.value = false
  }
}

async function handleCreateTag() {
  const name = newTagName.value.trim()
  if (!name) {
    ElMessage.warning('请输入标签名')
    return
  }
  creating.value = true
  try {
    await createTag(name)
    ElMessage.success(`标签「${name}」已创建`)
    newTagName.value = ''
    await fetchTags()
    if (selectedTags.value.length === 0) {
      const created = tags.value.find((t) => t.name === name)
      if (created) toggleTag(created)
    }
  } catch (err) {
    console.error('创建标签失败:', err)
    ElMessage.error('创建标签失败')
  } finally {
    creating.value = false
  }
}

function toggleTag(tag) {
  const idx = selectedTags.value.findIndex((t) => t.id === tag.id)
  if (idx >= 0) {
    selectedTags.value.splice(idx, 1)
  } else {
    selectedTags.value.push(tag)
  }
  page.value = 1
  fetchPhotosByTag()
}

function clearSelectedTags() {
  if (selectedTags.value.length === 0) return
  selectedTags.value = []
  page.value = 1
  fetchPhotosByTag()
}

async function fetchPhotosByTag() {
  if (selectedTags.value.length === 0) {
    photos.value = []
    total.value = 0
    return
  }
  loading.value = true
  try {
    // 后端按并集返回，命中标签数多的靠前
    const res = await searchByTags(
      selectedTags.value.map((t) => t.id),
      page.value,
      size.value
    )
    photos.value = res.records ?? []
    total.value = Number(res.total ?? 0)
  } catch (err) {
    console.error('加载标签照片失败:', err)
    ElMessage.error('加载标签照片失败')
  } finally {
    loading.value = false
  }
}

async function handleDeleteTag(tag) {
  try {
    await ElMessageBox.confirm(
      `删除标签「${tag.name}」不会删除照片本身，仅解除 ${tag.count} 张照片的标记。`,
      '确认删除标签',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await deleteTag(tag.id)
    ElMessage.success('标签已删除')
    const idx = selectedTags.value.findIndex((t) => t.id === tag.id)
    if (idx >= 0) {
      selectedTags.value.splice(idx, 1)
      page.value = 1
      fetchPhotosByTag()
    }
    await fetchTags()
  } catch (err) {
    console.error('删除标签失败:', err)
    ElMessage.error('删除标签失败')
  }
}

async function handlePickerConfirm(photoIds) {
  if (selectedTags.value.length !== 1 || photoIds.length === 0) return
  batchTagging.value = true
  try {
    const msg = await batchAddTag(photoIds, selectedTags.value[0].name)
    ElMessage.success(msg)
    await Promise.all([fetchTags(), fetchPhotosByTag()])
  } catch (err) {
    console.error('批量打标失败:', err)
    ElMessage.error('批量打标失败')
  } finally {
    batchTagging.value = false
  }
}

async function handleRemoveTag(photo) {
  const tag = selectedTags.value[0]
  if (!tag) return
  try {
    await removeTagFromPhoto(tag.id, photo.id)
    ElMessage.success('已移除标签')
    if (photos.value.length === 1 && page.value > 1) {
      page.value -= 1
    }
    await Promise.all([fetchTags(), fetchPhotosByTag()])
  } catch (err) {
    console.error('移除标签失败:', err)
    ElMessage.error('移除标签失败')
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
    await Promise.all([fetchTags(), fetchPhotosByTag()])
  } catch (err) {
    console.error('删除图片失败:', err)
    ElMessage.error('删除图片失败')
  }
}

function handleSizeChange(val) {
  size.value = val
  page.value = 1
  fetchPhotosByTag()
}

function handleCurrentChange(val) {
  page.value = val
  fetchPhotosByTag()
}

// keep-alive 下 onActivated 首次挂载和每次切回都会触发
onActivated(async () => {
  await fetchTags()
  if (selectedTags.value.length === 0) return
  // 同步选中标签的最新引用并刷新网格：其它页面可能已通过卡片菜单增删标签
  const synced = selectedTags.value
    .map((st) => tags.value.find((t) => t.id === st.id))
    .filter(Boolean)
  selectedTags.value = synced
  if (synced.length > 0) {
    fetchPhotosByTag()
  } else {
    photos.value = []
    total.value = 0
  }
})
</script>

<template>
  <div class="tags-page">
    <div class="tag-create-bar">
      <el-input
        v-model="newTagName"
        class="tag-create-bar__input"
        placeholder="输入新标签名，如：海边、金毛"
        clearable
        maxlength="30"
        @keyup.enter="handleCreateTag"
      >
        <template #prefix>
          <el-icon><Plus /></el-icon>
        </template>
      </el-input>
      <el-button type="primary" :icon="Plus" :loading="creating" @click="handleCreateTag">
        创建标签
      </el-button>
    </div>

    <div v-if="selectedTags.length > 0" class="selected-bar">
      <span class="selected-bar__label">已选 {{ selectedTags.length }} 个标签</span>
      <el-tag
        v-for="tag in selectedTags"
        :key="tag.id"
        class="selected-bar__item"
        type="primary"
        effect="dark"
        size="large"
        closable
        @close="toggleTag(tag)"
      >
        {{ tag.name }}
      </el-tag>
      <el-button class="selected-bar__clear" size="small" text type="primary" @click="clearSelectedTags">
        清空
      </el-button>
    </div>

    <div class="tags-page__section">
      <div class="tags-page__section-header">
        <h2 class="tags-page__title">全部标签</h2>
        <span class="tags-page__count">{{ tags.length }} 个</span>
        <el-input
          v-model="tagKeyword"
          class="tag-search"
          placeholder="搜索标签"
          clearable
          size="small"
        >
          <template #prefix>
            <el-icon><Search /></el-icon>
          </template>
        </el-input>
      </div>
      <div v-loading="tagsLoading" class="tag-list">
        <el-empty
          v-if="!tagsLoading && tags.length === 0"
          description="暂无标签，先在上方创建一个吧"
          :image-size="60"
        />
        <span
          v-else-if="filteredTags.length === 0"
          class="tag-list__no-match"
        >没有匹配「{{ tagKeyword }}」的标签</span>
        <template v-else>
          <el-tag
            v-for="tag in visibleTags"
            :key="tag.id"
            class="tag-list__item"
            :class="{ 'tag-list__item--active': selectedIds.has(tag.id) }"
            :type="selectedIds.has(tag.id) ? 'primary' : 'info'"
            :effect="selectedIds.has(tag.id) ? 'dark' : 'light'"
            size="large"
            closable
            @click="toggleTag(tag)"
            @close.stop="handleDeleteTag(tag)"
          >
            {{ tag.name }} ({{ tag.count }})
          </el-tag>
          <el-button
            v-if="hiddenTagCount > 0"
            size="small"
            text
            type="primary"
            @click="tagsExpanded = true"
          >展开剩余 {{ hiddenTagCount }} 个</el-button>
          <el-button
            v-else-if="tagsExpanded && !tagKeyword.trim() && tags.length > TAG_COLLAPSED_LIMIT"
            size="small"
            text
            type="primary"
            @click="tagsExpanded = false"
          >收起</el-button>
        </template>
      </div>
    </div>

    <div class="tags-page__section">
      <div class="tags-page__section-header">
        <h2 class="tags-page__title">
          {{
            selectedTags.length === 0
              ? '未选择标签'
              : selectedTags.length === 1
                ? `「${selectedTags[0].name}」的照片`
                : '多标签筛选结果'
          }}
        </h2>
        <span v-if="selectedTags.length > 0" class="tags-page__count">共 {{ total }} 张</span>
        <span
          v-if="selectedTags.length > 1"
          class="tags-page__count tags-page__sort-hint"
        >按命中标签数从多到少排序</span>
        <div class="tags-page__actions">
          <el-button
            v-if="selectedTags.length === 1"
            type="primary"
            plain
            size="small"
            :icon="FolderAdd"
            :loading="batchTagging"
            @click="pickerVisible = true"
          >从全部照片添加</el-button>
          <el-button
            v-if="selectedTags.length > 0 && photos.length > 0"
            size="small"
            @click="toggleSelectMode"
          >{{ selectMode ? '退出多选' : '选择多张图片' }}</el-button>
        </div>
      </div>

      <div v-if="selectMode" class="select-bar">
        <el-checkbox :model-value="allSelected" @change="toggleSelectAll">全选本页</el-checkbox>
        <span class="select-bar__count">已选 {{ selectedPhotoIds.length }} 张</span>
        <el-button
          size="small"
          type="primary"
          plain
          :loading="batchOperating"
          :disabled="selectedPhotoIds.length === 0"
          @click="handleBatchRemoveTag"
        >批量取消标签</el-button>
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
          v-if="selectedTags.length === 0"
          description="点击上方标签筛选照片，可选多个标签"
        />
        <el-empty
          v-else-if="!loading && photos.length === 0"
          description="所选标签下暂无照片"
        />

        <div v-else class="photo-grid">
          <PhotoCard
            v-for="photo in photos"
            :key="photo.id"
            :photo="photo"
            :context-tag="selectedTags.length === 1 ? selectedTags[0] : null"
            :selectable="selectMode"
            :selected="selectedPhotoIds.includes(photo.id)"
            :preview-list="photos"
            @remove-tag="handleRemoveTag"
            @tags-changed="fetchTags"
            @select="toggleSelectPhoto"
            @delete="handleDeletePhoto"
            @renamed="fetchPhotosByTag"
          />
        </div>
      </div>

      <div v-if="selectedTags.length > 0 && total > 0" class="tags-page__footer">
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

    <PhotoPickerDialog v-model="pickerVisible" @confirm="handlePickerConfirm" />
  </div>
</template>

<style scoped>
.tag-create-bar {
  display: flex;
  gap: 12px;
  padding: 16px;
  margin-bottom: 20px;
  background: #fff;
  border-radius: 8px;
  border: 1px solid #ebeef5;
}

.tag-create-bar__input {
  max-width: 360px;
}

.selected-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  padding: 12px 16px;
  margin-bottom: 20px;
  background: #ecf5ff;
  border: 1px solid #d9ecff;
  border-radius: 8px;
}

.selected-bar__label {
  font-size: 13px;
  font-weight: 600;
  color: #409eff;
}

.selected-bar__item {
  cursor: pointer;
}

.selected-bar__clear {
  margin-left: auto;
}

.tags-page__section {
  margin-bottom: 24px;
}

.tags-page__section-header {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
}

.tags-page__title {
  font-size: 18px;
  font-weight: 600;
  color: #303133;
}

.tags-page__count {
  font-size: 13px;
  color: #909399;
}

.tags-page__actions {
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

.tag-list {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  min-height: 40px;
}

.tag-search {
  width: 180px;
  margin-left: auto;
}

.tag-list__no-match {
  font-size: 13px;
  color: #c0c4cc;
}

.tag-list__item {
  cursor: pointer;
  user-select: none;
  transition: transform 0.15s;
}

.tag-list__item:hover {
  transform: translateY(-1px);
}

.tag-list__item--active {
  box-shadow: 0 2px 6px rgba(64, 158, 255, 0.3);
}

.photo-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(160px, 1fr));
  gap: 12px;
}

.tags-page__footer {
  display: flex;
  justify-content: center;
  margin-top: 20px;
}
</style>
