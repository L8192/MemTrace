package com.photo.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.photo.entity.Photo;
import com.photo.entity.PhotoTag;
import com.photo.entity.Tag;
import com.photo.mapper.PhotoMapper;
import com.photo.mapper.PhotoTagMapper;
import com.photo.mapper.TagMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class TagService {

    private final TagMapper tagMapper;
    private final PhotoTagMapper photoTagMapper;
    private final PhotoMapper photoMapper;

    /** 已存在则直接返回 */
    public Tag createTag(String name, String type) {
        Tag existing = tagMapper.selectOne(
                new LambdaQueryWrapper<Tag>().eq(Tag::getName, name)
        );
        if (existing != null) {
            return existing;
        }
        Tag tag = new Tag();
        tag.setName(name);
        tag.setType(type);
        tagMapper.insert(tag);
        return tag;
    }

    public List<Tag> listAll() {
        return tagMapper.selectList(null);
    }

    /** count 由 photo_tags 聚合，避免前端按标签逐个发起请求 */
    public List<Map<String, Object>> listAllWithCount() {
        List<Tag> tags = tagMapper.selectList(null);
        Map<Long, Long> counts = photoTagMapper.selectList(null).stream()
                .collect(Collectors.groupingBy(PhotoTag::getTagId, Collectors.counting()));
        return tags.stream().map(tag -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", tag.getId());
            item.put("name", tag.getName());
            item.put("type", tag.getType());
            item.put("count", counts.getOrDefault(tag.getId(), 0L));
            return item;
        }).collect(Collectors.toList());
    }


    public int batchAddTagToPhotos(List<Long> photoIds, String tagName) {
        if (photoIds == null || photoIds.isEmpty() || tagName == null || tagName.isBlank()) {
            return 0;
        }

        Tag tag = createTag(tagName.trim(), "manual");

        int count = 0;
        for (Long photoId : photoIds) {
            addTagToPhoto(photoId, tag.getId());
            count++;
        }
        return count;
    }

    public boolean addTagToPhoto(Long photoId, Long tagId) {
        Tag tag = tagMapper.selectById(tagId);
        if (tag == null) {
            throw new RuntimeException("标签不存在: " + tagId);
        }

        Photo photo = photoMapper.selectById(photoId);
        if (photo == null) {
            throw new RuntimeException("照片不存在: " + photoId);
        }

        Long exists = photoTagMapper.selectCount(
                new LambdaQueryWrapper<PhotoTag>()
                        .eq(PhotoTag::getPhotoId, photoId)
                        .eq(PhotoTag::getTagId, tagId)
        );
        if (exists > 0) return false;

        PhotoTag pt = new PhotoTag();
        pt.setPhotoId(photoId);
        pt.setTagId(tagId);
        int row = photoTagMapper.insert(pt);
        return row > 0;
    }

    public boolean removeTagFromPhoto(Long photoId, Long tagId) {
        LambdaQueryWrapper<PhotoTag> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(PhotoTag::getPhotoId, photoId)
                    .eq(PhotoTag::getTagId, tagId);

        int row = photoTagMapper.delete(queryWrapper);
        return row > 0;
    }

    public int removeTagFromPhotos(List<Long> photoIds, Long tagId) {
        if (photoIds == null || photoIds.isEmpty() || tagId == null) {
            return 0;
        }
        return photoTagMapper.delete(
                new LambdaQueryWrapper<PhotoTag>()
                        .eq(PhotoTag::getTagId, tagId)
                        .in(PhotoTag::getPhotoId, photoIds)
        );
    }

    public List<Photo> listPhotosByTag(Long tagId) {
        List<PhotoTag> relations = photoTagMapper.selectList(
                new LambdaQueryWrapper<PhotoTag>().eq(PhotoTag::getTagId, tagId)
        );
        if (relations.isEmpty()) return List.of();

        List<Long> photoIds = relations.stream()
                .map(PhotoTag::getPhotoId)
                .collect(Collectors.toList());

        return photoMapper.selectBatchIds(photoIds);
    }

    public List<Tag> listTagsByPhoto(Long photoId) {
        List<PhotoTag> relations = photoTagMapper.selectList(
                new LambdaQueryWrapper<PhotoTag>().eq(PhotoTag::getPhotoId, photoId)
        );
        if (relations.isEmpty()) return List.of();

        List<Long> tagIds = relations.stream()
                .map(PhotoTag::getTagId)
                .collect(Collectors.toList());

        return tagMapper.selectBatchIds(tagIds);
    }

    /** 删除标签，同时清理关联记录 */
    public void deleteTag(Long tagId) {
        Tag tag = tagMapper.selectById(tagId);
        if (tag == null) {
            throw new RuntimeException("标签不存在: " + tagId);
        }

        photoTagMapper.delete(
                new LambdaQueryWrapper<PhotoTag>().eq(PhotoTag::getTagId, tagId)
        );

        tagMapper.deleteById(tagId);
    }

    /**
     * 并集查询：命中标签多的排前面，命中数相同按 id 升序，
     * 否则翻页时顺序会跳变。数据量小，直接内存分页。
     */
    public Page<Photo> searchPhotosByTagIds(List<Long> tagIds, int page, int size) {
        Page<Photo> result = new Page<>(page, size);
        if (tagIds == null || tagIds.isEmpty()) {
            return result;
        }

        List<PhotoTag> relations = photoTagMapper.selectList(
                new LambdaQueryWrapper<PhotoTag>().in(PhotoTag::getTagId, tagIds));
        if (relations.isEmpty()) {
            return result;
        }

        Map<Long, Long> matchCount = relations.stream()
                .collect(Collectors.groupingBy(PhotoTag::getPhotoId, Collectors.counting()));

        List<Long> sortedIds = matchCount.entrySet().stream()
                .sorted(Map.Entry.<Long, Long>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .map(Map.Entry::getKey)
                .collect(Collectors.toList());

        result.setTotal(sortedIds.size());
        int from = (page - 1) * size;
        if (from >= sortedIds.size()) {
            result.setRecords(List.of());
            return result;
        }
        List<Long> pageIds = sortedIds.subList(from, Math.min(from + size, sortedIds.size()));

        Map<Long, Photo> photoMap = photoMapper.selectBatchIds(pageIds).stream()
                .collect(Collectors.toMap(Photo::getId, p -> p));
        result.setRecords(pageIds.stream()
                .map(photoMap::get)
                .filter(Objects::nonNull)
                .collect(Collectors.toList()));
        return result;
    }
}