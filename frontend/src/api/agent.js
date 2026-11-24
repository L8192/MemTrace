import request from './request'

// axios 无法逐块读取 SSE，这里用 fetch + ReadableStream 自己分帧
export async function agentChatStream(message, threshold, { onToken, onDone, onError, signal } = {}) {
  let response
  try {
    response = await fetch('/api/agent/chat/stream', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Accept: 'text/event-stream',
      },
      body: JSON.stringify({ message, threshold }),
      signal,
    })
  } catch (err) {
    onError?.(err)
    return
  }

  if (!response.ok || !response.body) {
    onError?.(new Error(`流式请求失败（HTTP ${response.status}）`))
    return
  }

  const reader = response.body.getReader()
  const decoder = new TextDecoder('utf-8')
  let buffer = ''

  // 一个事件块以空行分隔
  const dispatch = (block) => {
    let event = 'message'
    const dataLines = []
    for (const rawLine of block.split(/\r?\n/)) {
      if (!rawLine || rawLine.startsWith(':')) continue
      if (rawLine.startsWith('event:')) {
        event = rawLine.slice(6).trim()
      } else if (rawLine.startsWith('data:')) {
        dataLines.push(rawLine.slice(5).replace(/^ /, ''))
      }
    }
    if (!dataLines.length) return
    const raw = dataLines.join('\n')
    // 后端把数据包成 JSON 字符串，防止换行破坏分帧
    let payload = raw
    try {
      payload = JSON.parse(raw)
    } catch {
      // 非 JSON 按纯文本处理
    }
    if (event === 'token') onToken?.(String(payload))
    else if (event === 'done') onDone?.(payload)
    else if (event === 'error') onError?.(new Error(String(payload)))
  }

  try {
    for (;;) {
      const { value, done } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true })
      let sep = buffer.indexOf('\n\n')
      while (sep >= 0) {
        dispatch(buffer.slice(0, sep))
        buffer = buffer.slice(sep + 2)
        sep = buffer.indexOf('\n\n')
      }
    }
    if (buffer.trim()) dispatch(buffer)
  } catch (err) {
    onError?.(err)
  }
}

export function agentStatus() {
  return request.get('/api/agent/status')
}

export function agentHistory() {
  return request.get('/api/agent/history')
}

export function agentConfig() {
  return request.get('/api/agent/config')
}

// 留空的字段表示不修改该项
export function agentUpdateConfig({ apiKey, model, baseUrl, visionModel, visionBaseUrl, visionApiKey }) {
  const payload = {}
  if (apiKey) payload.apiKey = apiKey
  if (model) payload.model = model
  if (baseUrl) payload.baseUrl = baseUrl
  if (visionModel) payload.visionModel = visionModel
  if (visionBaseUrl) payload.visionBaseUrl = visionBaseUrl
  if (visionApiKey) payload.visionApiKey = visionApiKey
  return request.put('/api/agent/config', payload)
}

export function agentClearHistory() {
  return request.delete('/api/agent/history')
}

// range: last_hour / today / last_24h / last_7d / all
export function agentRunTag(label, threshold, range) {
  return request.post('/api/agent/tag', null, {
    params: { label, threshold, range },
    timeout: 60000,
  })
}

export function agentTagProgress(taskId) {
  return request.get('/api/agent/tag/progress', { params: { taskId } })
}

export function agentCancelTag(taskId) {
  return request.delete('/api/agent/tag', { params: { taskId } })
}
