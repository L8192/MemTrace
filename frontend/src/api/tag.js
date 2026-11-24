import request from './request'

export function listTags() {
  return request.get('/api/tags')
}

// 后端要求 type 必填，目前只有手动标签
export function createTag(name) {
  return request.post('/api/tags', null, {
    params: { name, type: 'manual' },
  })
}

export function batchAddTag(photoIds, tagName) {
  return request.post('/api/tags/batch', { photoIds, tagName })
}

export function removeTagFromPhoto(tagId, photoId) {
  return request.delete(`/api/tags/${tagId}/photos/${photoId}`)
}

export function removeTagFromPhotos(tagId, photoIds) {
  return request.delete(`/api/tags/${tagId}/photos/batch`, { data: { photoIds } })
}

export function deleteTag(tagId) {
  return request.delete(`/api/tags/${tagId}`)
}

export function addTagToPhoto(tagId, photoId) {
  return request.post(`/api/tags/${tagId}/photos/${photoId}`)
}

export function getTagsOfPhoto(photoId) {
  return request.get(`/api/tags/photo/${photoId}`)
}

// 并集查询，命中标签多的排前面；单个标签也走这里，传 [tagId]
export function searchByTags(tagIds, page = 1, size = 20) {
  return request.get('/api/search/tag/batch', {
    params: { tagIds: tagIds.join(','), page, size },
  })
}
