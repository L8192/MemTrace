package com.photo.controller;

import com.photo.common.Result;
import com.photo.dto.BatchPhotoIdsRequest;
import com.photo.dto.BatchTagRequest;
import com.photo.entity.Photo;
import com.photo.entity.Tag;
import com.photo.service.TagService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/tags")
@RequiredArgsConstructor
public class TagController {

    private final TagService tagService;

    @PostMapping
    public Tag create(@RequestParam String name,  @RequestParam String type) {
        return tagService.createTag(name, type);
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return tagService.listAllWithCount();
    }

    @PostMapping("/batch")
    public String batchAddTag(@RequestBody BatchTagRequest request) {
        int count = tagService.batchAddTagToPhotos(request.getPhotoIds(), request.getTagName());
        return "成功为 " + count + " 张图片打上标签：" + request.getTagName();
    }

    @PostMapping("/{tagId}/photos/{photoId}")
    public Result<Object> addToPhoto(@PathVariable Long tagId, @PathVariable Long photoId) {
        boolean add = tagService.addTagToPhoto(photoId, tagId);
        if(add){
            return Result.success();
        }else {
            return Result.fail("图片或标签不村庄，或图片已打上标签");
        }
    }

    @DeleteMapping("/{tagId}/photos/{photoId}")
    public Result<Object> removeFromPhoto(@PathVariable Long tagId, @PathVariable Long photoId) {
        boolean remove = tagService.removeTagFromPhoto(photoId, tagId);
        if(remove) {
            return Result.success();
        } else {
            return Result.fail("图片没有该标签，或标签已删除");
        }
    }

    @DeleteMapping("/{tagId}/photos/batch")
    public String batchRemoveFromPhotos(@PathVariable Long tagId,
                                        @RequestBody BatchPhotoIdsRequest request) {
        int count = tagService.removeTagFromPhotos(request.getPhotoIds(), tagId);
        return "已为 " + count + " 张图片移除标签";
    }

    @DeleteMapping("/{tagId}")
    public String deleteTag(@PathVariable Long tagId) {
        tagService.deleteTag(tagId);
        return "标签已删除";
    }

    @GetMapping("/{tagId}/photos")
    public List<Photo> photosByTag(@PathVariable Long tagId) {
        return tagService.listPhotosByTag(tagId);
    }

    @GetMapping("/photo/{photoId}")
    public List<Tag> tagsOfPhoto(@PathVariable Long photoId) {
        return tagService.listTagsByPhoto(photoId);
    }
}