package com.photo.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 视觉模型配置：打标时逐张看图识别。对话可能走 DeepSeek 等不支持视觉的提供方，
 * 识别仍可用 glm-4v-flash；留空则回退到 agent.* 的配置。
 */
@Data
@Component
@ConfigurationProperties(prefix = "agent.vision")
public class VisionProperties {

    /** OpenAI 兼容接口地址，如 https://open.bigmodel.cn/api/paas/v4/ */
    private String baseUrl;

    /** 留空则复用 agent.api-key */
    private String apiKey;

    private String model = "glm-4v-flash";
}
