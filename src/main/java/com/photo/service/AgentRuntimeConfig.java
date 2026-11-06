package com.photo.service;

import com.photo.config.AgentProperties;
import com.photo.config.VisionProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/**
 * 运行时 Agent 配置（对话 + 视觉），设置页可改，写在 data/app-config.properties，优先级高于 yml。
 * 视觉配置单独一份：对话可切到 DeepSeek 等不支持图片的提供方，打标仍需视觉模型（默认 glm-4v-flash）。
 */
@Slf4j
@Primary
@Component
public class AgentRuntimeConfig implements AgentKeyProvider {

    /** 与 SQLite 同目录，可用 -Dphoto.data-dir 覆盖 */
    private final Path configFile =
            Paths.get(System.getProperty("photo.data-dir", "./data"), "app-config.properties");
    private static final String KEY_API_KEY = "agent.api-key";
    private static final String KEY_MODEL = "agent.model";
    private static final String KEY_BASE_URL = "agent.base-url";
    private static final String KEY_VISION_API_KEY = "vision.api-key";
    private static final String KEY_VISION_MODEL = "vision.model";
    private static final String KEY_VISION_BASE_URL = "vision.base-url";

    private final AgentProperties defaults;
    private final VisionProperties visionDefaults;

    private volatile String apiKey;

    private volatile String model;

    private volatile String baseUrl;

    /** 留空表示复用对话的 Key */
    private volatile String visionApiKey;

    /** 默认 glm-4v-flash */
    private volatile String visionModel;

    private volatile String visionBaseUrl;

    public AgentRuntimeConfig(AgentProperties defaults, VisionProperties visionDefaults) {
        this.defaults = defaults;
        this.visionDefaults = visionDefaults;
        Properties saved = loadFromFile();
        this.apiKey = firstNonBlank(saved.getProperty(KEY_API_KEY), defaults.getApiKey());
        this.model = firstNonBlank(saved.getProperty(KEY_MODEL), defaults.getModel());
        this.baseUrl = firstNonBlank(saved.getProperty(KEY_BASE_URL), defaults.getBaseUrl());
        this.visionApiKey = saved.getProperty(KEY_VISION_API_KEY, "");
        this.visionModel = firstNonBlank(saved.getProperty(KEY_VISION_MODEL), visionDefaults.getModel());
        this.visionBaseUrl = firstNonBlank(saved.getProperty(KEY_VISION_BASE_URL), visionDefaults.getBaseUrl());
    }

    @Override
    public String getApiKey() {
        return apiKey;
    }

    public String getModel() {
        return model;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    /** 未单独配置时回退到当前对话 Key */
    public String getVisionApiKey() {
        return firstNonBlank(visionApiKey, apiKey);
    }

    public String getVisionModel() {
        return firstNonBlank(visionModel, visionDefaults.getModel());
    }

    public String getVisionBaseUrl() {
        return firstNonBlank(visionBaseUrl, visionDefaults.getBaseUrl());
    }

    public boolean isVisionConfigured() {
        String key = getVisionApiKey();
        String url = getVisionBaseUrl();
        return key != null && !key.isBlank() && url != null && !url.isBlank();
    }

    /** 更新对话配置并持久化；null 或空串表示不修改 */
    public void update(String newApiKey, String newModel, String newBaseUrl) {
        boolean changed = false;
        if (newApiKey != null && !newApiKey.isBlank()) {
            this.apiKey = newApiKey.trim();
            changed = true;
        }
        if (newModel != null && !newModel.isBlank()) {
            this.model = newModel.trim();
            changed = true;
        }
        if (newBaseUrl != null && !newBaseUrl.isBlank()) {
            this.baseUrl = newBaseUrl.trim();
            changed = true;
        }
        if (changed) {
            saveToFile();
        }
    }

    /** null 表示不修改，空串表示清空（回退到 yml / agent 配置） */
    public void updateVision(String newApiKey, String newModel, String newBaseUrl) {
        boolean changed = false;
        if (newApiKey != null) {
            this.visionApiKey = newApiKey.trim();
            changed = true;
        }
        if (newModel != null) {
            this.visionModel = newModel.trim();
            changed = true;
        }
        if (newBaseUrl != null) {
            this.visionBaseUrl = newBaseUrl.trim();
            changed = true;
        }
        if (changed) {
            saveToFile();
        }
    }

    private Properties loadFromFile() {
        Properties props = new Properties();
        try {
            if (Files.exists(configFile)) {
                try (InputStream in = Files.newInputStream(configFile)) {
                    props.load(in);
                }
            }
        } catch (Exception e) {
            log.warn("读取 data/app-config.properties 失败，回退到 yml 配置: {}", e.getMessage());
        }
        return props;
    }

    private void saveToFile() {
        try {
            Files.createDirectories(configFile.getParent());
            Properties props = loadFromFile();
            props.setProperty(KEY_API_KEY, apiKey == null ? "" : apiKey);
            props.setProperty(KEY_MODEL, model == null ? "" : model);
            props.setProperty(KEY_BASE_URL, baseUrl == null ? "" : baseUrl);
            props.setProperty(KEY_VISION_API_KEY, visionApiKey == null ? "" : visionApiKey);
            props.setProperty(KEY_VISION_MODEL, visionModel == null ? "" : visionModel);
            props.setProperty(KEY_VISION_BASE_URL, visionBaseUrl == null ? "" : visionBaseUrl);
            try (OutputStream out = Files.newOutputStream(configFile)) {
                props.store(out, "AI Album runtime settings");
            }
            log.info("Agent 配置已更新并写入 {}", configFile.toAbsolutePath());
        } catch (Exception e) {
            log.error("保存 Agent 配置失败: {}", e.getMessage());
        }
    }

    private static String firstNonBlank(String value, String fallback) {
        return value != null && !value.isBlank() ? value.trim() : fallback;
    }
}
