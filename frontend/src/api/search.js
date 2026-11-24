import request from './request'

// tagIds 可选：命中标签的照片会被加权（后端 0.3 * 1.1^n）
export function searchByText(q, topK, threshold, tagIds = []) {
  const params = { q, topK, threshold }
  if (tagIds && tagIds.length) params.tagIds = tagIds.join(',')
  return request.get('/api/search/text', { params })
}

export function searchByOcr(keyword, page = 1, size = 20) {
  return request.get('/api/search/ocr', { params: { keyword, page, size } })
}

// 不要手动设 Content-Type，让 axios 自己带 multipart boundary
export function searchByImage(file, topK, threshold) {
  const formData = new FormData()
  formData.append('file', file)
  formData.append('topK', topK)
  formData.append('threshold', threshold)
  return request.post('/api/search/image', formData)
}
