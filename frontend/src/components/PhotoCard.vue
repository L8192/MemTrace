<script setup>
import { ref, computed } from 'vue'
import { ElMessage } from 'element-plus'
import {
  MoreFilled,
  Picture as PictureIcon,
  WarningFilled,
  Search,
  Check,
} from '@element-plus/icons-vue'
import { listTags, addTagToPhoto, getTagsOfPhoto, removeTagFromPhoto } from '../api/tag'
import { photoRawUrl, renamePhoto } from '../api/photo'

const props = defineProps({
  photo: { type: Object, required: true },
  contextTag: { type: Object, default: null },
  // 多选模式下禁用大图预览，点击卡片只切换选中
  selectable: { type: Boolean, default: false },
  selected: { type: Boolean, default: false },
  // 大图左右翻页的顺序，不传则只预览当前照片
  previewList: { type: Array, default: null },
})
const emit = defineEmits(['remove-tag', 'tags-changed', 'select', 'delete', 'renamed'])

const previewPhotos = computed(() =>
  props.previewList && props.previewList.length ? props.previewList : [props.photo]
)

const previewUrls = computed(() =>
  props.selectable ? [] : previewPhotos.value.map((p) => photoRawUrl(p.id))
)

const previewIndex = computed(() => {
  const i = previewPhotos.value.findIndex((p) => p.id === props.photo.id)
  return i < 0 ? 0 : i
})

// 后端返回 ISO 字符串，这里只展示到分钟
function formatImportTime(iso) {
  if (!iso) return ''
  const d = new Date(iso)
  if (isNaN(d.getTime())) return iso
  const pad = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

const addDialogVisible = ref(false)
const allTags = ref([])
const existingTagIds = ref(new Set())
const addLoading = ref(false)
const addingId = ref(null)
const tagKeyword = ref('')

const addedTags = computed(() =>
  allTags.value.filter((t) => existingTagIds.value.has(t.id))
)
const availableTags = computed(() => {
  const kw = tagKeyword.value.trim().toLowerCase()
  return allTags.value.filter(
    (t) =>
      !existingTagIds.value.has(t.id) &&
      (!kw || t.name.toLowerCase().includes(kw))
  )
})

// 默认折叠为前 12 个，搜索时展示全部
const addTagsExpanded = ref(false)
const AVAILABLE_COLLAPSED_LIMIT = 12

const visibleAvailableTags = computed(() => {
  if (tagKeyword.value.trim() || addTagsExpanded.value) return availableTags.value
  return availableTags.value.slice(0, AVAILABLE_COLLAPSED_LIMIT)
})

const hiddenAvailableCount = computed(
  () => availableTags.value.length - visibleAvailableTags.value.length
)

const viewDialogVisible = ref(false)
const photoTags = ref([])
const viewLoading = ref(false)

function handleCommand(command) {
  switch (command) {
    case 'add-tag':
      openAddDialog()
      break
    case 'remove-tag':
      emit('remove-tag', props.photo)
      break
    case 'copy-path':
      handleCopyPath()
      break
    case 'view-tags':
      openViewDialog()
      break
    case 'rename':
      openRenameDialog()
      break
    case 'delete':
      emit('delete', props.photo)
      break
  }
}

async function openAddDialog() {
  addDialogVisible.value = true
  tagKeyword.value = ''
  addTagsExpanded.value = false
  addLoading.value = true
  try {
    // 并发拉全部标签与该照片已有标签，已有的置灰避免重复打标
    const [tags, existing] = await Promise.all([
      listTags(),
      getTagsOfPhoto(props.photo.id),
    ])
    allTags.value = tags ?? []
    existingTagIds.value = new Set((existing ?? []).map((t) => t.id))
  } catch (err) {
    console.error('加载标签失败:', err)
    ElMessage.error('加载标签失败，请确认后端服务已启动')
  } finally {
    addLoading.value = false
  }
}

async function handleAddTag(tag) {
  if (existingTagIds.value.has(tag.id)) return
  addingId.value = tag.id
  try {
    const res = await addTagToPhoto(tag.id, props.photo.id)
    if (res?.code === 400) {
      ElMessage.warning(res.message || '该照片已有此标签')
    } else {
      ElMessage.success(`已为照片打上标签「${tag.name}」`)
      existingTagIds.value.add(tag.id)
      emit('tags-changed')
    }
  } catch (err) {
    console.error('添加标签失败:', err)
    ElMessage.error('添加标签失败')
  } finally {
    addingId.value = null
  }
}

async function openViewDialog() {
  viewDialogVisible.value = true
  viewLoading.value = true
  try {
    photoTags.value = (await getTagsOfPhoto(props.photo.id)) ?? []
  } catch (err) {
    console.error('加载照片标签失败:', err)
    ElMessage.error('加载照片标签失败')
  } finally {
    viewLoading.value = false
  }
}

const removingTagId = ref(null)

async function handleRemovePhotoTag(tag) {
  removingTagId.value = tag.id
  try {
    await removeTagFromPhoto(props.photo.id, tag.id)
    ElMessage.success(`已移除标签「${tag.name}」`)
    photoTags.value = photoTags.value.filter((t) => t.id !== tag.id)
    emit('tags-changed')
  } catch (err) {
    console.error('移除标签失败:', err)
    ElMessage.error('移除标签失败')
  } finally {
    removingTagId.value = null
  }
}

async function handleCopyPath() {
  const text = props.photo.filePath
  try {
    // clipboard 在无权限或非安全上下文会挂起或拒绝，1s 超时兜底到 execCommand
    await Promise.race([
      navigator.clipboard.writeText(text),
      new Promise((_, reject) => setTimeout(reject, 1000)),
    ])
    ElMessage.success('路径已复制')
  } catch {
    try {
      const ta = document.createElement('textarea')
      ta.value = text
      ta.style.position = 'fixed'
      ta.style.opacity = '0'
      document.body.appendChild(ta)
      ta.select()
      document.execCommand('copy')
      document.body.removeChild(ta)
      ElMessage.success('路径已复制')
    } catch {
      ElMessage.warning('复制失败，请手动复制：' + text)
    }
  }
}

const renameDialogVisible = ref(false)
const renameInput = ref('')
const renaming = ref(false)

function openRenameDialog() {
  renameInput.value = props.photo.fileName
  renameDialogVisible.value = true
}

async function handleRenameConfirm() {
  const name = renameInput.value.trim()
  if (!name) {
    ElMessage.warning('文件名不能为空')
    return
  }
  renaming.value = true
  try {
    const res = await renamePhoto(props.photo.id, name)
    if (res?.code === 400) {
      ElMessage.error(res.message || '重命名失败')
      return
    }
    const updated = res?.data
    renameDialogVisible.value = false
    ElMessage.success('文件名已修改')
    emit('renamed', {
      id: props.photo.id,
      fileName: updated?.fileName ?? name,
      filePath: updated?.filePath,
    })
  } catch (err) {
    console.error('重命名失败:', err)
    ElMessage.error('重命名失败')
  } finally {
    renaming.value = false
  }
}
</script>

<template>
  <div
    class="photo-card"
    :class="{
      'photo-card--selectable': selectable,
      'photo-card--selected': selected,
    }"
  >
    <div class="photo-card__img-wrap" @click="selectable && emit('select', photo)">
      <el-image
        class="photo-card__img"
        :src="photoRawUrl(photo.id)"
        :preview-src-list="previewUrls"
        :initial-index="previewIndex"
        preview-teleported
        fit="cover"
        loading="lazy"
      >
        <template #error>
          <div class="photo-card__placeholder photo-card__placeholder--error">
            <el-icon :size="22"><WarningFilled /></el-icon>
            <span>文件不存在</span>
          </div>
        </template>
        <template #placeholder>
          <div class="photo-card__placeholder">
            <el-icon :size="28" class="is-loading"><PictureIcon /></el-icon>
          </div>
        </template>
      </el-image>

      <div v-if="selectable" class="photo-card__check" @click.stop="emit('select', photo)">
        <div class="photo-card__checkbox" :class="{ 'is-checked': selected }">
          <el-icon v-if="selected" :size="14" color="#fff"><Check /></el-icon>
        </div>
      </div>

      <div v-if="selectable && selected" class="photo-card__selected-mask" />
    </div>

    <div class="photo-card__footer">
      <div
        class="photo-card__name"
        :title="photo.filePath + (photo.importTime ? '\n导入时间：' + formatImportTime(photo.importTime) : '')"
      >{{ photo.fileName }}</div>
      <el-dropdown
        trigger="click"
        placement="top-end"
        @command="handleCommand"
      >
        <button class="photo-card__more" type="button" @click.stop>
          <el-icon :size="16"><MoreFilled /></el-icon>
        </button>
        <template #dropdown>
          <el-dropdown-menu>
            <el-dropdown-item command="add-tag">添加标签</el-dropdown-item>
            <el-dropdown-item v-if="contextTag" command="remove-tag">
              移除标签「{{ contextTag.name }}」
            </el-dropdown-item>
            <el-dropdown-item command="view-tags">已有标签</el-dropdown-item>
            <el-dropdown-item command="copy-path">复制文件路径</el-dropdown-item>
            <el-dropdown-item command="rename" divided>修改文件名</el-dropdown-item>
            <el-dropdown-item command="delete">删除图片</el-dropdown-item>
          </el-dropdown-menu>
        </template>
      </el-dropdown>
    </div>

    <el-dialog
      v-model="renameDialogVisible"
      title="修改文件名"
      width="420px"
      append-to-body
      destroy-on-close
    >
      <el-input
        v-model="renameInput"
        placeholder="输入新的文件名"
        clearable
        @keyup.enter="handleRenameConfirm"
      />
      <p class="rename-dialog__hint">
        只修改文件名，不移动所在文件夹；不写扩展名时沿用原扩展名
      </p>
      <template #footer>
        <el-button size="small" @click="renameDialogVisible = false">取消</el-button>
        <el-button size="small" type="primary" :loading="renaming" @click="handleRenameConfirm">
          确定
        </el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="addDialogVisible"
      title="添加标签"
      width="420px"
      append-to-body
      destroy-on-close
    >
      <div v-loading="addLoading" class="tag-dialog-body">
        <el-empty
          v-if="!addLoading && allTags.length === 0"
          description="暂无标签，请先在标签页创建"
          :image-size="60"
        />
        <template v-else>
          <p class="tag-dialog__tip">已有标签</p>
          <div class="tag-dialog__list tag-dialog__list--existing">
            <el-tag
              v-for="tag in addedTags"
              :key="tag.id"
              class="tag-dialog__item tag-dialog__item--static"
              type="info"
              effect="plain"
              size="large"
            >{{ tag.name }}</el-tag>
            <span v-if="addedTags.length === 0" class="tag-dialog__empty">暂无</span>
          </div>

          <el-divider class="tag-dialog__divider" />

          <p class="tag-dialog__tip">可添加标签（点击即打标）</p>
          <el-input
            v-model="tagKeyword"
            class="tag-dialog__search"
            placeholder="搜索标签名"
            clearable
          >
            <template #prefix>
              <el-icon><Search /></el-icon>
            </template>
          </el-input>
          <div class="tag-dialog__list">
            <el-tag
              v-for="tag in visibleAvailableTags"
              :key="tag.id"
              class="tag-dialog__item"
              type="primary"
              size="large"
              @click="handleAddTag(tag)"
            >
              {{ tag.name }}
              <span v-if="addingId === tag.id">...</span>
            </el-tag>
            <span v-if="availableTags.length === 0" class="tag-dialog__empty">
              {{ tagKeyword ? '没有匹配的标签' : '没有可添加的标签' }}
            </span>
            <el-button
              v-if="hiddenAvailableCount > 0"
              size="small"
              text
              type="primary"
              @click="addTagsExpanded = true"
            >展开剩余 {{ hiddenAvailableCount }} 个</el-button>
            <el-button
              v-else-if="addTagsExpanded && !tagKeyword.trim() && availableTags.length > AVAILABLE_COLLAPSED_LIMIT"
              size="small"
              text
              type="primary"
              @click="addTagsExpanded = false"
            >收起</el-button>
          </div>
        </template>
      </div>
    </el-dialog>

    <el-dialog
      v-model="viewDialogVisible"
      title="已有标签"
      width="420px"
      append-to-body
      destroy-on-close
    >
      <div v-loading="viewLoading" class="tag-dialog-body">
        <el-empty
          v-if="!viewLoading && photoTags.length === 0"
          description="该照片暂无标签"
          :image-size="60"
        />
        <template v-else>
          <p class="tag-dialog__tip">点击标签右侧 × 可移除</p>
          <div class="tag-dialog__list">
            <el-tag
              v-for="tag in photoTags"
              :key="tag.id"
              class="tag-dialog__item"
              size="large"
              :closable="removingTagId !== tag.id"
              @close="handleRemovePhotoTag(tag)"
            >
              {{ tag.name }}
              <span v-if="removingTagId === tag.id">...</span>
            </el-tag>
          </div>
        </template>
      </div>
    </el-dialog>
  </div>
</template>

<style scoped>
.photo-card {
  position: relative;
  background: #fff;
  border-radius: 8px;
  overflow: hidden;
  border: 1px solid #ebeef5;
  transition: box-shadow 0.2s;
}

.photo-card:hover {
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.08);
}

.photo-card__img {
  display: block;
  width: 100%;
  aspect-ratio: 1 / 1;
}

.photo-card__img-wrap {
  position: relative;
  cursor: pointer;
}

.photo-card__check {
  position: absolute;
  top: 10px;
  left: 10px;
  z-index: 2;
  display: flex;
  align-items: center;
  justify-content: center;
}

.photo-card__checkbox {
  width: 22px;
  height: 22px;
  border-radius: 50%;
  border: 2px solid #fff;
  background: rgba(0, 0, 0, 0.25);
  box-shadow: 0 1px 4px rgba(0, 0, 0, 0.3);
  display: flex;
  align-items: center;
  justify-content: center;
  transition: all 0.15s;
  cursor: pointer;
}

.photo-card__checkbox.is-checked {
  background: #409eff;
  border-color: #409eff;
}

.photo-card__check:hover .photo-card__checkbox {
  border-color: #409eff;
}

.photo-card__selected-mask {
  position: absolute;
  inset: 0;
  background: rgba(64, 158, 255, 0.15);
  border: 2px solid #409eff;
  border-radius: inherit;
  pointer-events: none;
  z-index: 1;
}

.photo-card--selected {
  border-color: #409eff;
  box-shadow: 0 0 0 1px #409eff;
}

.rename-dialog__hint {
  margin: 10px 0 0;
  font-size: 12px;
  color: #909399;
}

.photo-card__placeholder {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  height: 100%;
  background: #f5f7fa;
  color: #c0c4cc;
}

.photo-card__placeholder--error {
  flex-direction: column;
  gap: 4px;
  font-size: 12px;
}

.photo-card__footer {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 6px 6px 6px 10px;
}

.photo-card__more {
  flex-shrink: 0;
  width: 24px;
  height: 24px;
  border: none;
  border-radius: 4px;
  background: transparent;
  color: #909399;
  display: flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: background 0.15s, color 0.15s;
  padding: 0;
}

.photo-card__more:hover,
.photo-card__more:focus-visible {
  background: #ecf5ff;
  color: #409eff;
}

.photo-card__name {
  flex: 1;
  min-width: 0;
  font-size: 12px;
  color: #606266;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.tag-dialog-body {
  min-height: 100px;
}

.tag-dialog__tip {
  margin: 0 0 10px;
  font-size: 13px;
  color: #909399;
}

.tag-dialog__divider {
  margin: 14px 0;
}

.tag-dialog__search {
  margin-bottom: 12px;
}

.tag-dialog__empty {
  font-size: 13px;
  color: #c0c4cc;
}

.tag-dialog__list {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}

.tag-dialog__item {
  cursor: pointer;
}

.tag-dialog__item--static {
  cursor: default;
}
</style>
