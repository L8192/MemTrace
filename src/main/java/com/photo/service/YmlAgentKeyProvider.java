package com.photo.service;

import com.photo.config.AgentProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 默认实现：从 application.yml 的 agent.api-key 读取 */
@Component
@RequiredArgsConstructor
public class YmlAgentKeyProvider implements AgentKeyProvider {

    private final AgentProperties agentProperties;

    @Override
    public String getApiKey() {
        return agentProperties.getApiKey();
    }
}
