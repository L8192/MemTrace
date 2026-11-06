package com.photo.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "agent")
public class AgentProperties {

    /** 智谱 OpenAI 兼容接口地址 */
    private String baseUrl;

    /** 对话模型 */
    private String model;

    /** 智谱 API Key，留空则 Agent 功能不可用 */
    private String apiKey;
}
