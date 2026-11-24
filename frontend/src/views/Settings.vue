<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Key, Lock } from '@element-plus/icons-vue'
import { agentConfig, agentUpdateConfig } from '../api/agent'
import { resetAllData } from '../api/photo'

const loading = ref(false)
const saving = ref(false)
const config = ref({
  apiKey: '',
  configured: false,
  model: '',
  baseUrl: '',
  visionModel: '',
  visionBaseUrl: '',
  visionKeyConfigured: false,
})
// Key 留空表示不修改；模型与接口地址预填当前值，可改为其它服务
const newKey = ref('')
const newModel = ref('')
const newBaseUrl = ref('')
// 视觉模型（打标用）单独配置：对话模型不支持图片输入时可指定其它服务
const newVisionModel = ref('')
const newVisionBaseUrl = ref('')
const newVisionKey = ref('')
const DEFAULT_MODEL = 'glm-4-flash'
const DEFAULT_VISION_MODEL = 'glm-4v-flash'

async function loadConfig() {
  loading.value = true
  try {
    config.value = await agentConfig()
    newModel.value = config.value.model || DEFAULT_MODEL
    newBaseUrl.value = config.value.baseUrl || ''
    newVisionModel.value = config.value.visionModel || DEFAULT_VISION_MODEL
    newVisionBaseUrl.value = config.value.visionBaseUrl || ''
  } catch (err) {
    console.error('读取 Agent 配置失败:', err)
    ElMessage.error('读取配置失败，请确认后端服务已启动')
  } finally {
    loading.value = false
  }
}

async function saveConfig() {
  const key = newKey.value.trim()
  const model = newModel.value.trim()
  const baseUrl = newBaseUrl.value.trim()
  const visionModel = newVisionModel.value.trim()
  const visionBaseUrl = newVisionBaseUrl.value.trim()
  const visionKey = newVisionKey.value.trim()
  if (!key && !model && !baseUrl && !visionModel && !visionBaseUrl && !visionKey) {
    ElMessage.warning('请至少填写一项配置')
    return
  }
  if (baseUrl && !/^https?:\/\//.test(baseUrl)) {
    ElMessage.warning('接口地址需以 http:// 或 https:// 开头')
    return
  }
  if (visionBaseUrl && !/^https?:\/\//.test(visionBaseUrl)) {
    ElMessage.warning('视觉模型接口地址需以 http:// 或 https:// 开头')
    return
  }
  saving.value = true
  try {
    const res = await agentUpdateConfig({
      apiKey: key || undefined,
      model: model || undefined,
      baseUrl: baseUrl || undefined,
      visionModel: visionModel || undefined,
      visionBaseUrl: visionBaseUrl || undefined,
      visionApiKey: visionKey || undefined,
    })
    if (res.success) {
      ElMessage.success(res.message || '配置已更新')
      newKey.value = ''
      newVisionKey.value = ''
      await loadConfig()
    } else {
      ElMessage.error(res.message || '保存失败')
    }
  } catch (err) {
    console.error('保存 Agent 配置失败:', err)
    ElMessage.error('保存失败，请稍后重试')
  } finally {
    saving.value = false
  }
}

onMounted(loadConfig)

async function resetData() {
  try {
    await ElMessageBox.confirm(
      '将清空数据库中的全部照片记录、向量、标签和对话历史，且无法恢复。磁盘上的图片文件不会被删除。确定重置吗？',
      '确认重置',
      { type: 'warning', confirmButtonText: '确定重置', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  try {
    const res = await resetAllData()
    if (res && res.success) {
      ElMessage.success(res.message || '数据已重置')
      // 通知首页退回“全部”模式，避免沿用扫描模式把文件重新导入
      sessionStorage.setItem('memtrace:dataReset', '1')
      await loadConfig()
    } else {
      ElMessage.error((res && res.message) || '重置失败')
    }
  } catch (err) {
    console.error('重置数据失败:', err)
    ElMessage.error('重置失败，请稍后重试')
  }
}
</script>

<template>
  <div class="settings-page">
    <h2 class="settings-page__title">设置</h2>

    <el-card v-loading="loading" class="settings-card" shadow="never">
      <template #header>
        <div class="settings-card__header">
          <el-icon><Key /></el-icon>
          <span>Agent API Key</span>
        </div>
      </template>

      <div class="settings-row">
        <span class="settings-row__label">当前 Key</span>
        <span class="settings-row__value">
          <template v-if="config.configured">
            <el-tag type="success" size="small" effect="light">已配置</el-tag>
            <code class="settings-key">{{ config.apiKey }}</code>
          </template>
          <el-tag v-else type="info" size="small" effect="light">未配置</el-tag>
        </span>
      </div>

      <div class="settings-row">
        <span class="settings-row__label">模型</span>
        <span class="settings-row__value settings-row__value--plain">{{ config.model || '-' }}</span>
      </div>

      <div class="settings-row">
        <span class="settings-row__label">接口地址</span>
        <span class="settings-row__value settings-row__value--plain">{{ config.baseUrl || '-' }}</span>
      </div>

      <div class="settings-row">
        <span class="settings-row__label">视觉模型</span>
        <span class="settings-row__value settings-row__value--plain">
          {{ config.visionModel || '-' }}（{{ config.visionBaseUrl || '-' }}）
        </span>
      </div>

      <el-divider />

      <div class="settings-form">
        <span class="settings-form__label">接口地址</span>
        <el-input
          v-model="newBaseUrl"
          clearable
          placeholder="https://open.bigmodel.cn/api/paas/v4/"
          class="settings-form__input settings-form__input--wide"
        />
      </div>
      <div class="settings-form">
        <span class="settings-form__label">模型</span>
        <el-input
          v-model="newModel"
          clearable
          :placeholder="DEFAULT_MODEL"
          class="settings-form__input"
        />
      </div>
      <div class="settings-form">
        <span class="settings-form__label">API Key</span>
        <el-input
          v-model="newKey"
          type="password"
          show-password
          clearable
          placeholder="留空表示不修改当前 Key"
          :prefix-icon="Lock"
          class="settings-form__input"
        />
      </div>

      <el-divider />

      <div class="settings-section__title">
        <span>视觉模型（Agent 打详细标签用）</span>
        <el-tag
          :type="config.visionKeyConfigured ? 'success' : 'warning'"
          size="small"
          effect="light"
        >
          {{ config.visionKeyConfigured ? '可用' : '未配置' }}
        </el-tag>
      </div>
      <div class="settings-form">
        <span class="settings-form__label">视觉接口地址</span>
        <el-input
          v-model="newVisionBaseUrl"
          clearable
          placeholder="https://open.bigmodel.cn/api/paas/v4/"
          class="settings-form__input settings-form__input--wide"
        />
      </div>

      <div class="settings-form">
        <span class="settings-form__label">视觉模型</span>
        <el-input
          v-model="newVisionModel"
          clearable
          :placeholder="DEFAULT_VISION_MODEL"
          class="settings-form__input"
        />
      </div>

      <div class="settings-form">
        <span class="settings-form__label">视觉 API Key</span>
        <el-input
          v-model="newVisionKey"
          type="password"
          show-password
          clearable
          placeholder="留空表示复用对话模型的 Key"
          :prefix-icon="Lock"
          class="settings-form__input"
        />
      </div>

      <div class="settings-actions">
        <el-button type="primary" :loading="saving" @click="saveConfig">保存</el-button>
      </div>
      <el-divider />

      <div class="settings-danger">
        <div class="settings-danger__info">
          <div class="settings-danger__title">重置数据库</div>
          <p class="settings-tip settings-danger__hint">
            清空数据库中的全部照片记录、向量、标签和对话历史（磁盘上的图片文件不会被删除），操作不可恢复。
          </p>
        </div>
        <el-button type="danger" plain @click="resetData">重置</el-button>
      </div>
    </el-card>
  </div>
</template>

<style scoped>
.settings-page {
  max-width: 720px;
}

.settings-page__title {
  margin: 0 0 16px;
  font-size: 20px;
  color: #303133;
}

.settings-card__header {
  display: flex;
  align-items: center;
  gap: 8px;
  font-weight: 600;
  color: #303133;
}

.settings-row {
  display: flex;
  align-items: center;
  padding: 8px 0;
}

.settings-row__label {
  width: 96px;
  flex-shrink: 0;
  font-size: 13px;
  color: #909399;
}

.settings-row__value {
  display: flex;
  align-items: center;
  gap: 8px;
}

.settings-row__value--plain {
  font-size: 13px;
  color: #606266;
}

.settings-key {
  padding: 2px 8px;
  border-radius: 4px;
  background: #f5f7fa;
  font-size: 13px;
  color: #303133;
  letter-spacing: 0.5px;
}

.settings-form {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 10px;
}

.settings-form__label {
  width: 96px;
  flex-shrink: 0;
  font-size: 13px;
  color: #909399;
}

.settings-section__title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 6px;
  font-size: 14px;
  font-weight: 600;
  color: #303133;
}

.settings-form__input {
  max-width: 420px;
}

.settings-form__input--wide {
  max-width: 480px;
}

.settings-form__hint {
  margin: 0 0 14px 108px;
  line-height: 1.6;
}

.settings-actions {
  margin-left: 108px;
}

.settings-tip {
  margin: 10px 0 0;
  font-size: 12px;
  color: #c0c4cc;
}

.settings-danger {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.settings-danger__title {
  font-size: 14px;
  font-weight: 600;
  color: #f56c6c;
}

.settings-danger__hint {
  margin: 6px 0 0;
  max-width: 520px;
  line-height: 1.6;
}
</style>
