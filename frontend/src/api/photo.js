import request from './request'

export function getPhotos(page = 1, size = 20, sort = 'takenAt', recentDays = null) {
  const params = { page, size, sort }
  if (recentDays && recentDays > 0) params.recentDays = recentDays
  return request.get('/api/photos', { params })
}

export function photoRawUrl(id) {
  return `/api/photos/${id}/raw`
}

// 后端按反斜杠风格的前缀做 LIKE 匹配，先把分隔符统一掉
export function scanAndList(path, page = 1, size = 20, ocr = true) {
  const normalized = path.replace(/\//g, '\\')
  return request.post('/api/photos/scan-and-list', null, {
    params: { path: normalized, page, size, ocr },
    // 大文件夹逐张提取 EXIF 会超过默认的 30 秒
    timeout: 600000,
  })
}

export function cleanMissing() {
  return request.post('/api/photos/clean-missing')
}

export function getIndexProgress() {
  return request.get('/api/photos/index-progress')
}

export function deletePhoto(photoId) {
  return request.delete(`/api/photos/${photoId}`)
}

export function deletePhotos(photoIds) {
  return request.delete('/api/photos', { data: { photoIds } })
}

export function renamePhoto(photoId, newFileName) {
  return request.put(`/api/photos/${photoId}/rename`, { newFileName })
}

export function unscanPhotos(photoIds) {
  return request.post('/api/photos/unscan', { photoIds })
}

// 只清数据库，磁盘上的图片保留
export function resetAllData() {
  return request.post('/api/photos/reset', null, { timeout: 60000 })
}
