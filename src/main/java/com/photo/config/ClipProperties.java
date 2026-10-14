package com.photo.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "clip")
public class ClipProperties {

    private int topK = 10;

    /** 文搜图阈值：文本 vs 图像，分数天然偏低 */
    private double textSimilarityThreshold = 0.39;

    /** 图搜图阈值：图像 vs 图像，分数天然偏高 */
    private double imageSimilarityThreshold = 0.75;

    /** 粗标签可识别性阈值 */
    private double recognizabilityThreshold = 0.30;

    /** Agent 候选图数量 */
    private int agentCandidateLimit = 50;
}