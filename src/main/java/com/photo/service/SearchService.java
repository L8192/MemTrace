package com.photo.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.photo.dto.SearchResult;
import com.photo.entity.Photo;
import com.photo.entity.PhotoTag;
import com.photo.mapper.PhotoMapper;
import com.photo.mapper.PhotoTagMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class SearchService {

    private final ClipService clipService;
    private final VectorService vectorService;
    private final PhotoMapper photoMapper;
    private final PhotoTagMapper photoTagMapper;

    /** 文搜图：不带标签条件 */
    public SearchResult searchByText(String query, int topK, double threshold) {
        return searchByText(query, topK, threshold, List.of());
    }

    /**
     * 混合搜索：命中选中标签的照片按 0.3 * 1.1^n 加权（n 为命中的选中标签数），
     * 再按加权分降序取 topK；不选标签时退化为纯向量搜索。
     */
    public SearchResult searchByText(String query, int topK, double threshold,
                                     List<Long> tagIds) {
        SearchResult result = new SearchResult();

        float[] queryVec = clipService.encodeText(query);
        if (queryVec == null) {
            result.setPhotos(List.of());
            return result;
        }

        // 不预卡阈值：标签加权可能把向量分偏低的照片顶上来
        List<Map.Entry<Long, Float>> all = vectorService.scoreAll(queryVec);

        // photoId → 命中的选中标签数
        Map<Long, Long> tagHitCount = new HashMap<>();
        if (tagIds != null && !tagIds.isEmpty()) {
            List<PhotoTag> relations = photoTagMapper.selectList(
                    new LambdaQueryWrapper<PhotoTag>().in(PhotoTag::getTagId, tagIds));
            tagHitCount = relations.stream()
                    .collect(Collectors.groupingBy(PhotoTag::getPhotoId, Collectors.counting()));
        }

        List<Map.Entry<Long, Double>> hits = new ArrayList<>();
        for (Map.Entry<Long, Float> e : all) {
            long n = tagHitCount.getOrDefault(e.getKey(), 0L);
            double score = e.getValue();
            if (n > 0) {
                score += 0.3 * Math.pow(1.1, n);
            }
            if (score >= threshold) {
                hits.add(Map.entry(e.getKey(), score));
            }
        }

        hits.sort(Map.Entry.<Long, Double>comparingByValue().reversed());
        if (hits.size() > topK) {
            hits = hits.subList(0, topK);
        }

        result.setTopSimilarity(hits.isEmpty() ? 0.0 : hits.get(0).getValue());
        result.setSuggestAgent(hits.isEmpty());
        List<Long> ids = hits.stream().map(Map.Entry::getKey).toList();
        result.setPhotos(loadPhotosInOrder(ids));
        return result;
    }

    public List<Photo> searchByImage(File imageFile, int topK, double threshold) {
        float[] queryVec = clipService.encodeImage(imageFile);
        if (queryVec == null) {
            return List.of();
        }

        List<Map.Entry<Long, Float>> hits = vectorService.searchWithScores(queryVec, topK, threshold);

        List<Long> ids = hits.stream().map(Map.Entry::getKey).toList();
        return loadPhotosInOrder(ids);
    }

    /** 对 ocr_text 做 LIKE 匹配（还没上 FTS5），按导入时间倒序 */
    public Page<Photo> searchByOcr(String keyword, int page, int size) {
        LambdaQueryWrapper<Photo> wrapper = new LambdaQueryWrapper<Photo>()
                .like(Photo::getOcrText, keyword)
                .orderByDesc(Photo::getImportTime);
        return photoMapper.selectPage(new Page<>(page, size), wrapper);
    }

    private List<Photo> loadPhotosInOrder(List<Long> ids) {
        if (ids.isEmpty()) return List.of();

        List<Photo> photos = photoMapper.selectBatchIds(ids);
        Map<Long, Photo> map = photos.stream()
                .collect(Collectors.toMap(Photo::getId, p -> p));

        return ids.stream()
                .map(map::get)
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
    }
}