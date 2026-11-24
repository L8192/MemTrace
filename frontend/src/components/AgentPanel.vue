<script setup>
import { ref, watch, nextTick, computed } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ChatDotRound, Close, Promotion, Delete, MagicStick, Loading, QuestionFilled } from '@element-plus/icons-vue'
import { agentChatStream, agentStatus, agentHistory, agentClearHistory, agentRunTag, agentTagProgress } from '../api/agent'
import { textSearchThreshold } from '../utils/searchPrefs'

const router = useRouter()

const visible = ref(false)
const configured = ref(true) // null 表示尚未探测到状态
const messages = ref([])
const input = ref('')
const inputBoxRef = ref(null)
const sending = ref(false)
const tagging = ref(false)
const listRef = ref(null)
const guideVisible = ref(false)

watch(visible, async (val) => {
  if (!val) return
  clearInput()
  try {
    const status = await agentStatus()
    configured.value = status.configured
    if (status.configured && messages.value.length === 0) {
      const history = await agentHistory()
      messages.value = history.map((h) => ({
        role: h.role,
        content: h.content,
      }))
      scrollToBottom()
    }
  } catch {
    configured.value = false
  }
})

function scrollToBottom() {
  nextTick(() => {
    if (listRef.value) listRef.value.scrollTop = listRef.value.scrollHeight
  })
}

// 浏览器自动填充会直接改写 DOM 值而不同步 v-model，所以除了清 v-model 还要清 DOM
function clearInput() {
  input.value = ''
  nextTick(() => {
    const dom = inputBoxRef.value?.$el?.querySelector('input')
    if (dom && dom.value) {
      dom.value = ''
    }
  })
}

const showThinking = computed(() => {
  if (tagging.value) return true
  if (!sending.value) return false
  const last = messages.value[messages.value.length - 1]
  return !last || last.role !== 'agent' || !last.content
})

async function handleSend() {
  const text = input.value.trim()
  if (!text || sending.value) return
  input.value = ''
  messages.value.push({ role: 'user', content: text })
  // 先占位一条 Agent 气泡，流式 token 直接追加到它上面
  messages.value.push({ role: 'agent', content: '' })
  const agentIndex = messages.value.length - 1
  scrollToBottom()

  sending.value = true
  let settled = false
  let finalReply = null
  try {
    // 带上搜索页当前阈值档位，Agent 搜索与搜索页保持一致
    await agentChatStream(text, textSearchThreshold.value, {
      onToken(token) {
        messages.value[agentIndex].content += token
        scrollToBottom()
      },
      onDone(reply) {
        settled = true
        // 以服务端最终文本为准，兜底修正流式截断造成的差异
        if (reply.text != null && messages.value[agentIndex].content !== reply.text) {
          messages.value[agentIndex].content = reply.text
        }
        scrollToBottom()
        finalReply = reply
      },
      onError(err) {
        settled = true
        const msg = err?.message || '请求失败'
        if (!messages.value[agentIndex].content) {
          messages.value[agentIndex].content = /未配置/.test(msg)
            ? msg
            : `请求失败：${msg}`
        }
        scrollToBottom()
      },
    })
    // 流结束再执行动作，期间保持输入禁用
    if (finalReply) await handleAction(finalReply)
  } catch (err) {
    console.error('Agent 请求失败:', err)
    if (!settled && !messages.value[agentIndex].content) {
      messages.value[agentIndex].content = '请求失败，请确认后端服务已启动'
    }
    scrollToBottom()
  } finally {
    sending.value = false
  }
}

async function handleAction(reply) {
  const params = reply.params || {}

  // 跳转搜索页联动，对话框保持打开便于继续追问
  if (reply.action === 'search' && params.q) {
    const query = { q: String(params.q), auto: '1' }
    if (Array.isArray(params.tagIds) && params.tagIds.length) {
      query.tagIds = params.tagIds.join(',')
    }
    router.push({ path: '/search', query })
    return
  }

  // 打标需用户确认：视觉模型逐张分析有成本
  if (reply.action === 'tag' && params.label) {
    const count = Number(params.count)
    const countText = Number.isFinite(count) && count > 0 ? `约 ${count} 张` : '全部'
    // 时间范围限定处理哪些照片，避免把之前已打过标签的旧照片再识别一遍
    const range = params.range || 'all'
    const rangeText = {
      last_hour: '最近 1 小时导入的',
      today: '今天导入的',
      last_24h: '最近 24 小时导入的',
      last_7d: '最近 7 天导入的',
    }[range] || ''
    const scopeText = rangeText ? `${rangeText}${countText}候选照片` : `图库中${countText}候选照片`
    try {
      await ElMessageBox.confirm(
        `将把${scopeText}逐张识别并打上详细标签（如犬种「金毛」）。` +
        `图片较多时耗时较长（每张约 1~2 秒）。确定执行吗？`,
        '确认打标',
        { confirmButtonText: '执行打标', cancelButtonText: '取消', type: 'warning' }
      )
    } catch {
      messages.value.push({ role: 'agent', content: '已取消打标操作。' })
      scrollToBottom()
      return
    }

    tagging.value = true
    try {
      // 门槛与搜索页档位一致；后端立即返回任务 ID，逐张识别在后台跑
      const task = await agentRunTag(String(params.label), textSearchThreshold.value, range)
      if (!task.taskId) {
        messages.value.push({ role: 'agent', content: `打标未执行：${task.message || '任务创建失败'}` })
        scrollToBottom()
        return
      }

      const scopePrefix = task.rangeText && task.range !== 'all' ? `【${task.rangeText}】` : ''
      const index =
        messages.value.push({ role: 'agent', content: `${scopePrefix}正在识别并打标：0/${task.total}` }) - 1
      scrollToBottom()

      let p = task
      while (p.status === 'running') {
        await new Promise((resolve) => setTimeout(resolve, 1500))
        p = await agentTagProgress(task.taskId)
        messages.value[index].content =
          `${scopePrefix}正在识别并打标：${p.processed}/${p.total}（已打标 ${p.tagged} 张）`
        scrollToBottom()
      }

      messages.value[index].content =
        p.status === 'done' ? `打标完成：${p.message}` : `打标失败：${p.message || '请稍后重试'}`
    } catch (err) {
      console.error('打标失败:', err)
      messages.value.push({ role: 'agent', content: '打标执行失败，请稍后重试。' })
    } finally {
      tagging.value = false
      scrollToBottom()
    }
  }
}

async function handleClear() {
  try {
    await ElMessageBox.confirm('确定清空全部对话记录吗？', '清空对话', {
      confirmButtonText: '清空',
      cancelButtonText: '取消',
      type: 'warning',
    })
  } catch {
    return
  }
  try {
    await agentClearHistory()
  } catch { /* 后端失败也清空本地 */ }
  messages.value = []
  ElMessage.success('对话已清空')
}
</script>

<template>
  <!-- 悬浮球开关，面板打开时隐藏 -->
  <el-button
    v-show="!visible"
    class="agent-fab"
    type="primary"
    circle
    size="large"
    @click="visible = true"
  >
    <el-icon :size="24"><ChatDotRound /></el-icon>
  </el-button>

  <div class="agent-panel" :class="{ 'agent-panel--open': visible }">
    <div class="agent-panel__inner">
      <div class="agent-panel__header">
        <el-icon color="#409eff"><MagicStick /></el-icon>
        <span class="agent-panel__title">AI 助手</span>
        <el-button
          class="agent-panel__clear"
          :icon="QuestionFilled"
          text
          size="small"
          title="功能介绍与使用指南"
          @click="guideVisible = true"
        >指南</el-button>
        <el-button
          :icon="Delete"
          text
          size="small"
          @click="handleClear"
        >清空</el-button>
        <el-button
          :icon="Close"
          text
          size="small"
          title="关闭"
          @click="visible = false"
        />
      </div>

      <div v-if="configured === false" class="agent-panel__guide">
        <el-empty description="Agent 功能尚未配置" :image-size="80">
          <p class="agent-panel__guide-text">
            需要一个智谱 API Key 才能使用 AI 助手。<br />
            请到 <b>https://open.bigmodel.cn</b> 免费领取 Key，<br />
            然后到 <b>设置</b> 页填入「API Key」，保存后立即生效。
          </p>
        </el-empty>
      </div>

      <template v-else>
        <div ref="listRef" class="agent-panel__list">
          <el-empty
            v-if="messages.length === 0"
            description="和我聊聊你的照片吧，比如：帮我找狗的图片"
            :image-size="70"
          />
          <div
            v-for="(msg, i) in messages"
            :key="i"
            class="agent-msg"
            :class="`agent-msg--${msg.role}`"
          >
            <div class="agent-msg__bubble">{{ msg.content }}</div>
          </div>

          <div v-if="showThinking" class="agent-msg agent-msg--agent">
            <div class="agent-msg__bubble agent-msg__bubble--loading">
              <el-icon class="is-loading"><Loading /></el-icon>
              {{ tagging ? '正在调用视觉模型打标…' : 'Agent 正在思考…' }}
            </div>
          </div>
        </div>

        <div class="agent-panel__input">
          <el-input
            ref="inputBoxRef"
            v-model="input"
            name="agent-message"
            autocomplete="off"
            placeholder="输入消息，如：帮我找狗的图片"
            :disabled="sending || tagging"
            @keyup.enter="handleSend"
          />
          <el-button
            type="primary"
            :icon="Promotion"
            :loading="sending || tagging"
            @click="handleSend"
          />
        </div>
      </template>
    </div>

    <el-dialog v-model="guideVisible" title="AI 助手 · 功能介绍与使用指南" width="440">
      <div class="agent-guide">
        <h4>我能做什么</h4>
        <ul>
          <li><b>找照片</b>：说"帮我找狗的图片"，自动跳到搜索页展示结果（面板保持打开，可继续追问）</li>
          <li><b>判断标签可行性</b>：说"给狗打物种标签"，会先判断这个粗标签是否合理，不合理会说明原因</li>
          <li><b>批量打标</b>：粗标签可行时统计候选数量与费用，确认后由视觉模型逐张看图，打上更细的标签（如犬种「金毛」）</li>
          <li><b>按时间范围打标</b>：说"给刚导入的图片打标签"（按最近 1 小时理解）或"给今天导入的图片打标签"，只处理新照片，之前已打过标签的旧照片不会重复识别</li>
        </ul>
        <h4>打标流程</h4>
        <ol>
          <li>Agent 判断粗标签是否可行（如"开心"这类情绪词会被拒绝）</li>
          <li>CLIP 粗筛统计候选照片数量，并告知预计费用（只统计所选时间范围内导入的照片）</li>
          <li>弹窗等你确认后，视觉模型逐张看图：属于该标签体系（如"物种"下的猫、狗、宠物）就打上实际类别，无关照片自动跳过</li>
          <li>面板实时显示进度，完成后汇报处理数与打标数</li>
        </ol>
        <h4>对话与记忆</h4>
        <ul>
          <li>回复为<b>流式输出</b>，边生成边显示</li>
          <li>聊天记录已<b>持久化到本地数据库</b>，重启后依然保留，最多保留最近 <b>50 条</b></li>
          <li>Agent 只"回忆"最近 <b>20 条</b>对话，更早的内容不再放进上下文，但界面上仍可见</li>
          <li>可随时点"清空"重置对话（记忆与历史一并删除）</li>
        </ul>
        <h4>费用说明</h4>
        <p>
          对话与打标使用智谱 glm-4-flash / glm-4v-flash，
          名义费用约 0.1~0.2 元 / 100 张，
          但这两个都是<b>免费模型，实际花费为 0</b>。
        </p>
        <h4>小贴士</h4>
        <ul>
          <li>Agent 搜索与搜索页的相似度档位联动，切档位即生效</li>
          <li>照片很多时打标较慢（每张约 2~5 秒），请耐心等待</li>
          <li>对话模型与视觉模型都在<b>设置</b>页配置，保存后立即生效，无需重启</li>
        </ul>
        <h4>图库常用操作</h4>
        <ul>
          <li><b>多选</b>：点"选择多张图片"进入多选，再点一次退出；跨页选择不丢失，可全选当前页</li>
          <li><b>批量处理</b>：多选后可批量删除、取消扫描（不再显示且搜索不到）</li>
          <li><b>改名</b>：图片右上角三点菜单 → 修改文件名</li>
          <li><b>看大图</b>：点缩略图打开大图后可点左右箭头，或用键盘 ← / → 切换上一张、下一张，Esc 关闭</li>
          <li><b>扫描</b>：扫描文件夹时可用开关决定是否同时做 OCR 文字识别，关闭后扫描更快</li>
          <li><b>扫描顺序</b>：缩略图先出现，向量索引与 OCR 都在后台线程池完成，不阻塞首页</li>
        </ul>
      </div>
    </el-dialog>
  </div>
</template>

<style scoped>
.agent-fab {
  position: fixed;
  right: 28px;
  bottom: 28px;
  width: 52px;
  height: 52px;
  z-index: 2000;
  box-shadow: 0 4px 16px rgba(64, 158, 255, 0.4);
}

/* 停靠面板：宽度动画占位，与 el-main 平级（flex 布局自动挤占主内容空间） */
.agent-panel {
  width: 0;
  flex-shrink: 0;
  overflow: hidden;
  background: #fff;
  border-left: 1px solid transparent;
  transition: width 0.25s ease;
}

.agent-panel--open {
  width: 400px;
  border-left-color: #e4e7ed;
}

/* 内层固定宽度：动画期间内容不回流 */
.agent-panel__inner {
  width: 400px;
  height: 100%;
  display: flex;
  flex-direction: column;
}

.agent-panel__header {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 48px;
  padding: 0 12px;
  border-bottom: 1px solid #ebeef5;
  flex-shrink: 0;
}

.agent-panel__title {
  font-size: 15px;
  font-weight: 600;
  color: #303133;
}

.agent-panel__clear {
  margin-left: auto;
}

.agent-panel__guide {
  padding-top: 80px;
}

.agent-panel__guide-text {
  font-size: 13px;
  color: #606266;
  line-height: 1.8;
}

.agent-panel__guide-text code {
  background: #f5f7fa;
  padding: 1px 6px;
  border-radius: 4px;
  color: #e6a23c;
}

.agent-panel__list {
  flex: 1;
  overflow-y: auto;
  padding: 12px;
}

.agent-msg {
  display: flex;
  margin-bottom: 14px;
}

.agent-msg--user {
  justify-content: flex-end;
}

.agent-msg--agent {
  justify-content: flex-start;
}

.agent-msg__bubble {
  max-width: 85%;
  padding: 9px 12px;
  border-radius: 10px;
  font-size: 13px;
  line-height: 1.6;
  word-break: break-word;
  white-space: pre-wrap;
}

.agent-msg--user .agent-msg__bubble {
  background: #409eff;
  color: #fff;
  border-top-right-radius: 2px;
}

.agent-msg--agent .agent-msg__bubble {
  background: #f4f4f5;
  color: #303133;
  border-top-left-radius: 2px;
}

.agent-msg__bubble--loading {
  color: #909399;
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.agent-panel__input {
  display: flex;
  gap: 8px;
  padding: 12px;
  border-top: 1px solid #ebeef5;
  flex-shrink: 0;
}

.agent-guide {
  max-height: 65vh;
  overflow-y: auto;
}

.agent-guide h4 {
  margin: 14px 0 6px;
  font-size: 14px;
  color: #409eff;
}

.agent-guide h4:first-child {
  margin-top: 0;
}

.agent-guide ul,
.agent-guide ol {
  margin: 0;
  padding-left: 20px;
  font-size: 13px;
  color: #606266;
  line-height: 1.9;
}

.agent-guide p {
  margin: 0;
  font-size: 13px;
  color: #606266;
  line-height: 1.9;
}
</style>
