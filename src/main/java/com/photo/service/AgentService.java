package com.photo.service;

import com.photo.config.ClipProperties;
import com.photo.mapper.PhotoMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class AgentService {

    private final ClipService clipService;
    private final VectorService vectorService;
    private final ClipProperties clipProperties;
    private final PhotoMapper photoMapper;

    public Map<String, Object> checkLabel(String coarseLabel) {
        Map<String, Object> result = new HashMap<>();
        result.put("label", coarseLabel);

        if (vectorService.size() == 0) {
            result.put("recognizable", false);
            result.put("message", "数据库为空，请先扫描图片");
            return result;
        }

        float[] labelVec = clipService.encodeText(coarseLabel);
        if (labelVec == null) {
            result.put("recognizable", false);
            result.put("message", "CLIP 编码失败");
            return result;
        }

        // 取前 20 个最相似的图片求平均分
        double avg = vectorService.averageTopSimilarity(labelVec, 20);
        boolean recognizable = avg >= clipProperties.getRecognizabilityThreshold();

        result.put("recognizable", recognizable);
        result.put("avgSimilarity", avg);
        result.put("message", recognizable
                ? "CLIP 可以识别该标签"
                : "CLIP 对该标签识别度较低");
        return result;
    }

    /**
     * 只做向量打分统计候选，不调视觉模型、不产生费用。
     *
     * @param range 只统计该范围内导入的照片，避免重复统计已打过标的旧照片
     */
    public Map<String, Object> estimateTagCandidates(String coarseLabel, double threshold, String range) {
        Map<String, Object> result = new HashMap<>();
        String label = coarseLabel == null ? "" : coarseLabel.trim();
        result.put("label", label);
        result.put("threshold", threshold);
        result.put("range", TagTimeRange.normalize(range));
        result.put("rangeText", TagTimeRange.describe(range));

        if (label.isEmpty()) {
            result.put("count", 0);
            result.put("message", "标签名不能为空");
            return result;
        }
        if (vectorService.size() == 0) {
            result.put("count", 0);
            result.put("message", "图库为空，请先扫描图片");
            return result;
        }
        float[] labelVec = clipService.encodeText(label);
        if (labelVec == null) {
            result.put("count", 0);
            result.put("message", "CLIP 编码失败，请确认 CLIP 服务已启动");
            return result;
        }

        LocalDateTime cutoff = TagTimeRange.cutoff(range);
        Set<Long> importedInRange = TagTimeRange.importedIds(photoMapper, cutoff);
        int count = (int) vectorService.scoreAll(labelVec).stream()
                .filter(e -> e.getValue() >= threshold)
                .filter(e -> importedInRange == null || importedInRange.contains(e.getKey()))
                .count();
        String scope = cutoff == null ? "" : "在" + TagTimeRange.describe(range) + "导入的照片中，";
        result.put("count", count);
        result.put("costText", count > 0
                ? String.format("名义费用约 %.2f~%.2f 元（按 100 张 0.1~0.2 元估算；"
                        + "实际使用的 glm-4v-flash 为免费模型，费用为 0）",
                        count * 0.001, count * 0.002)
                : "");
        result.put("message", count > 0
                ? scope + "CLIP 粗筛出 " + count + " 张候选照片"
                : scope + "当前门槛下没有找到与「" + label + "」相符的照片");
        return result;
    }
}
