<script setup>
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Picture as PictureIcon, WarningFilled, Check } from '@element-plus/icons-vue'
import { getPhotos, photoRawUrl } from '../api/photo'

const visible = defineModel({ type: Boolean, default: false })
const emit = defineEmits(['confirm'])

const photos = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(20)
const loading = ref(false)

// 跨页保留选中：Map 存 id -> photo，翻页不丢
const selected = ref(new Map())

const pageSizes = [20, 40, 60, 100]

async function fetchPhotos() {
  loading.value = true
  try {
    const res = await getPhotos(page.value, size.value)
    photos.value = res.records ?? []
    total.value = Number(res.total ?? 0)
  } catch (err) {
    console.error('加载照片失败:', err)
    ElMessage.error('加载照片失败，请确认后端服务已启动')
  } finally {
    loading.value = false
  }
}

function toggleSelect(photo) {
  if (selected.value.has(photo.id)) {
    selected.value.delete(photo.id)
  } else {
    selected.value.set(photo.id, photo)
  }
}

function isSelected(id) {
  return selected.value.has(id)
}

function handleConfirm() {
  emit('confirm', [...selected.value.keys()])
  visible.value = false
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

watch(visible, (val) => {
  if (val) {
    selected.value = new Map()
    page.value = 1
    fetchPhotos()
  }
})
</script>

<template>
  <el-dialog
    v-model="visible"
    title="选择照片"
    width="80%"
    top="5vh"
    destroy-on-close
  >
    <div v-loading="loading" class="picker-body">
      <el-empty
        v-if="!loading && photos.length === 0"
        description="暂无照片，请先到相册页扫描文件夹"
      />

      <div v-else class="picker-grid">
        <div
          v-for="photo in photos"
          :key="photo.id"
          class="picker-card"
          :class="{ 'picker-card--active': isSelected(photo.id) }"
          @click="toggleSelect(photo)"
        >
          <el-image
            class="picker-card__img"
            :src="photoRawUrl(photo.id)"
            fit="cover"
            loading="lazy"
          >
            <template #error>
              <div class="picker-card__placeholder">
                <el-icon :size="22"><WarningFilled /></el-icon>
              </div>
            </template>
            <template #placeholder>
              <div class="picker-card__placeholder">
                <el-icon :size="24" class="is-loading"><PictureIcon /></el-icon>
              </div>
            </template>
          </el-image>
          <div class="picker-card__name" :title="photo.filePath">{{ photo.fileName }}</div>
          <div v-if="isSelected(photo.id)" class="picker-card__check">
            <el-icon><Check /></el-icon>
          </div>
        </div>
      </div>

      <div class="picker-footer">
        <el-pagination
          v-model:current-page="page"
          v-model:page-size="size"
          :total="total"
          :page-sizes="pageSizes"
          layout="total, sizes, prev, pager, next"
          background
          @size-change="handleSizeChange"
          @current-change="handleCurrentChange"
        />
      </div>
    </div>

    <template #footer>
      <span class="picker-selected-count">已选 {{ selected.size }} 张</span>
      <el-button @click="visible = false">取 消</el-button>
      <el-button
        type="primary"
        :disabled="selected.size === 0"
        @click="handleConfirm"
      >确 定</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.picker-body {
  min-height: 300px;
}

.picker-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(140px, 1fr));
  gap: 12px;
}

.picker-card {
  position: relative;
  background: #fff;
  border-radius: 8px;
  overflow: hidden;
  border: 2px solid #ebeef5;
  cursor: pointer;
  transition: border-color 0.15s, box-shadow 0.15s;
}

.picker-card:hover {
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.08);
}

.picker-card--active {
  border-color: #409eff;
  box-shadow: 0 0 0 2px rgba(64, 158, 255, 0.2);
}

.picker-card__img {
  display: block;
  width: 100%;
  aspect-ratio: 1 / 1;
}

.picker-card__placeholder {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  height: 100%;
  background: #f5f7fa;
  color: #c0c4cc;
}

.picker-card__name {
  padding: 6px 8px;
  font-size: 12px;
  color: #606266;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.picker-card__check {
  position: absolute;
  top: 6px;
  right: 6px;
  width: 22px;
  height: 22px;
  border-radius: 50%;
  background: #409eff;
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 13px;
}

.picker-footer {
  display: flex;
  justify-content: center;
  margin-top: 16px;
}

.picker-selected-count {
  margin-right: 12px;
  font-size: 13px;
  color: #606266;
}
</style>
