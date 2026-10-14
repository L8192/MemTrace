package com.photo.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.photo.config.ClipProperties;
import com.photo.entity.PhotoVector;
import com.photo.mapper.PhotoVectorMapper;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
@RequiredArgsConstructor
public class VectorService {

    private final PhotoVectorMapper photoVectorMapper;
    private final ClipProperties clipProperties;

    private final Map<Long, float[]> cache = new ConcurrentHashMap<>();

    @PostConstruct
    public void loadAll() {
        try {
            List<PhotoVector> all = photoVectorMapper.selectAllVectors();
            for (PhotoVector pv : all) {
                byte[] bytes = pv.getVector();
                if (bytes == null || bytes.length == 0) {
                    log.warn("向量为空，跳过 photoId={}", pv.getPhotoId());
                    continue;
                }
                cache.put(pv.getPhotoId(), bytesToFloatArray(bytes));
            }
            log.info("向量缓存加载完成: {} 条", cache.size());
        } catch (Exception e) {
            log.error("向量缓存加载失败", e);
        }
    }


    public void clearAll() {
        photoVectorMapper.delete(null);
        cache.clear();
        log.info("向量缓存已清空");
    }

    public void saveVector(Long photoId, float[] vector) {
        photoVectorMapper.delete(
                new LambdaQueryWrapper<PhotoVector>().eq(PhotoVector::getPhotoId, photoId)
        );

        PhotoVector pv = new PhotoVector();
        pv.setPhotoId(photoId);
        pv.setVector(floatArrayToBytes(vector));
        pv.setModel("chinese-clip-vit-base-patch16");
        photoVectorMapper.insert(pv);

        cache.put(photoId, vector);
    }

    /**
     * 同步清理数据库记录与内存缓存。删除 / 取消扫描 / 清理失效照片时必须调用，
     * 否则缓存里残留的 photoId 会被搜出来，后续按 id 查照片拿到 null。
     */
    public void removeVector(Long photoId) {
        if (photoId == null) {
            return;
        }
        photoVectorMapper.delete(
                new LambdaQueryWrapper<PhotoVector>().eq(PhotoVector::getPhotoId, photoId)
        );
        cache.remove(photoId);
    }

    public void removeVectors(Collection<Long> photoIds) {
        if (photoIds == null || photoIds.isEmpty()) {
            return;
        }
        for (Long photoId : photoIds) {
            removeVector(photoId);
        }
    }

    public List<Long> searchByVector(float[] query, int topK) {
        if (cache.isEmpty()) return List.of();

        List<Map.Entry<Long, Float>> scored = new ArrayList<>();
        for (Map.Entry<Long, float[]> entry : cache.entrySet()) {
            scored.add(Map.entry(entry.getKey(), cosine(query, entry.getValue())));
        }

        return scored.stream()
                .sorted(Comparator.<Map.Entry<Long, Float>>comparingDouble(Map.Entry::getValue).reversed())
                .limit(topK)
                .map(Map.Entry::getKey)
                .toList();
    }

    /** 返回分数 >= minScore 的 Top-K，按相似度降序 */
    public List<Map.Entry<Long, Float>> searchWithScores(float[] query, int topK, double minScore) {
        if (cache.isEmpty()) return List.of();

        List<Map.Entry<Long, Float>> scored = new ArrayList<>();
        for (Map.Entry<Long, float[]> entry : cache.entrySet()) {
            float sim = cosine(query, entry.getValue());
            if (sim >= minScore) {
                scored.add(Map.entry(entry.getKey(), sim));
            }
        }

        return scored.stream()
                .sorted(Comparator.<Map.Entry<Long, Float>>comparingDouble(Map.Entry::getValue).reversed())
                .limit(topK)
                .toList();
    }

    /** 不卡阈值不截断：混合搜索要先看全量分数再加权 */
    public List<Map.Entry<Long, Float>> scoreAll(float[] query) {
        if (cache.isEmpty()) return List.of();

        return cache.entrySet().stream()
                .map(e -> Map.entry(e.getKey(), cosine(query, e.getValue())))
                .sorted(Comparator.<Map.Entry<Long, Float>>comparingDouble(Map.Entry::getValue).reversed())
                .toList();
    }

    public double averageTopSimilarity(float[] query, int topK) {
        if (cache.isEmpty()) return 0.0;

        return cache.values().stream()
                .map(v -> cosine(query, v))
                .sorted(Comparator.reverseOrder())
                .limit(topK)
                .mapToDouble(Float::doubleValue)
                .average()
                .orElse(0.0);
    }

    public int size() {
        return cache.size();
    }

    private float cosine(float[] a, float[] b) {
        float sum = 0f;
        int len = Math.min(a.length, b.length);
        for (int i = 0; i < len; i++) {
            sum += a[i] * b[i];
        }
        return sum;
    }

    private byte[] floatArrayToBytes(float[] array) {
        ByteBuffer buffer = ByteBuffer.allocate(array.length * 4);
        for (float f : array) buffer.putFloat(f);
        return buffer.array();
    }

    private float[] bytesToFloatArray(byte[] bytes) {
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        float[] array = new float[bytes.length / 4];
        for (int i = 0; i < array.length; i++) array[i] = buffer.getFloat();
        return array;
    }


    public float[] getVector(Long photoId) {
        return cache.get(photoId);
    }
}