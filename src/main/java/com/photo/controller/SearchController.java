package com.photo.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.photo.config.ClipProperties;
import com.photo.dto.SearchResult;
import com.photo.entity.Photo;
import com.photo.mapper.PhotoTagMapper;
import com.photo.service.SearchService;
import com.photo.service.TagService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.util.List;

@RestController
@RequestMapping("/api/search")
@RequiredArgsConstructor
public class SearchController {

    private final SearchService searchService;
    private final ClipProperties clipProperties;
    private final TagService tagService;

    /** tagIds 可选，逗号分隔的标签条件 */
    @GetMapping("/text")
    public SearchResult searchByText(
            @RequestParam String q,
            @RequestParam(required = false) Integer topK,
            @RequestParam(required = false) Double threshold,
            @RequestParam(required = false) String tagIds) {
        int k = topK != null ? topK : clipProperties.getTopK();
        double t = threshold != null ? threshold : clipProperties.getTextSimilarityThreshold();
        List<Long> ids = tagIds == null || tagIds.isBlank() ? List.of()
                : java.util.Arrays.stream(tagIds.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(Long::valueOf)
                .collect(java.util.stream.Collectors.toList());
        return searchService.searchByText(q, k, t, ids);
    }

    @PostMapping("/image")
    public List<Photo> searchByImage(
            @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) Integer topK,
            @RequestParam(required = false) Double threshold) throws Exception {

        File temp = File.createTempFile("query_", "_" + file.getOriginalFilename());
        file.transferTo(temp);

        try {
            int k = topK != null ? topK : clipProperties.getTopK();
            double t = threshold != null ? threshold : clipProperties.getImageSimilarityThreshold();
            return searchService.searchByImage(temp, k, t);
        } finally {
            temp.delete();
        }
    }

    /**
     * 标签搜索：返回命中任一标签的照片（并集），命中标签数多的排前面。
     */
    @GetMapping("/tag/batch")
    public Page<Photo> searchByTags(
            @RequestParam String tagIds,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        List<Long> ids = java.util.Arrays.stream(tagIds.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(Long::valueOf)
                .collect(java.util.stream.Collectors.toList());
        return tagService.searchPhotosByTagIds(ids, page, size);
    }

    /** OCR 关键词模糊匹配，暂不开放给 Agent */
    @GetMapping("/ocr")
    public Page<Photo> searchByOcr(
            @RequestParam String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (keyword == null || keyword.isBlank()) {
            return new Page<>(page, size);
        }
        return searchService.searchByOcr(keyword.trim(), page, size);
    }

}