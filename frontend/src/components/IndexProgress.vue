<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { getIndexProgress } from '../api/photo'

// 轮询 /api/photos/index-progress。CLIP 单张约 0.5 秒、4 线程并发，小批量导入时进度可能在
// 两次轮询之间就清零，因此结束后再保留 8 秒“已完成”，避免用户完全看不到索引状态。
const EMPTY = { total: 0, completed: 0, failed: 0, pending: 0, active: false }
const GRACE_MS = 8000

const progress = ref({ vector: EMPTY, ocr: EMPTY })
const visible = ref(false)
let timer = null
let hideTimer = null
let lastTotal = null

const vector = computed(() => progress.value.vector ?? EMPTY)
const ocr = computed(() => progress.value.ocr ?? EMPTY)

const showVector = computed(() => Number(vector.value.total ?? 0) > 0)
const showOcr = computed(() => Number(ocr.value.total ?? 0) > 0)

const vectorText = computed(() => {
  const pending = Number(vector.value.pending ?? 0)
  const failed = Number(vector.value.failed ?? 0)
  if (pending > 0) return `剩余 ${pending} 张未扫描` + (failed > 0 ? `，${failed} 张失败` : '')
  if (failed > 0) return `${failed} 张失败`
  return '已完成'
})

const ocrText = computed(() => {
  const pending = Number(ocr.value.pending ?? 0)
  const failed = Number(ocr.value.failed ?? 0)
  if (pending > 0) return `剩余 ${pending} 张未识别` + (failed > 0 ? `，${failed} 张失败` : '')
  if (failed > 0) return `${failed} 张失败`
  return '已完成'
})

function hasWork(p) {
  return Number(p?.pending ?? 0) > 0 || Number(p?.failed ?? 0) > 0
}

function markActive() {
  visible.value = true
  if (hideTimer) clearTimeout(hideTimer)
  hideTimer = setTimeout(() => {
    visible.value = false
  }, GRACE_MS)
}

async function fetchProgress() {
  try {
    const res = await getIndexProgress()
    const v = res?.vector ?? EMPTY
    const o = res?.ocr ?? EMPTY
    progress.value = { vector: v, ocr: o }

    const total = Number(v.total ?? 0) + Number(o.total ?? 0)
    const busy = hasWork(v) || hasWork(o)
    const imported = lastTotal !== null && total !== lastTotal
    lastTotal = total

    if (busy || imported) markActive()
  } catch {
  }
}

onMounted(() => {
  fetchProgress()
  timer = setInterval(fetchProgress, 1000)
})

onUnmounted(() => {
  if (timer) clearInterval(timer)
  if (hideTimer) clearTimeout(hideTimer)
})
</script>

<template>
  <div v-if="visible" class="index-progress">
    <div v-if="showVector" class="index-progress__row">
      <span class="index-progress__label">图像索引</span>
      <span class="index-progress__count">{{ vectorText }}</span>
    </div>
    <div v-if="showOcr" class="index-progress__row">
      <span class="index-progress__label">OCR 识别</span>
      <span class="index-progress__count">{{ ocrText }}</span>
    </div>
  </div>
</template>

<style scoped>
.index-progress {
  padding: 12px 20px 16px;
  border-top: 1px solid #f0f2f5;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.index-progress__row {
  font-size: 12px;
  line-height: 18px;
}

.index-progress__label {
  color: #606266;
  margin-right: 6px;
}

.index-progress__count {
  color: #909399;
}
</style>
