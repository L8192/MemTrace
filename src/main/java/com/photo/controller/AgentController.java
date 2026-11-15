package com.photo.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.photo.config.ClipProperties;
import com.photo.dto.AgentReply;
import com.photo.dto.ChatHistoryItem;
import com.photo.service.AgentChatService;
import com.photo.service.AgentRuntimeConfig;
import com.photo.service.AgentTagService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/agent")
@RequiredArgsConstructor
public class AgentController {

    private final AgentChatService agentChatService;
    private final AgentRuntimeConfig agentConfig;
    private final AgentTagService agentTagService;
    private final ClipProperties clipProperties;

    /** 是否已配置 + 当前模型 */
    @GetMapping("/status")
    public Map<String, Object> status() {
        return Map.of(
                "configured", agentChatService.isConfigured(),
                "model", agentConfig.getModel()
        );
    }

    /** Key 以掩码返回 */
    @GetMapping("/config")
    public Map<String, Object> config() {
        String key = agentConfig.getApiKey();
        boolean configured = key != null && !key.isBlank();
        return Map.of(
                "apiKey", configured ? mask(key) : "",
                "configured", configured,
                "model", agentConfig.getModel(),
                "baseUrl", agentConfig.getBaseUrl(),
                "visionModel", agentConfig.getVisionModel(),
                "visionBaseUrl", agentConfig.getVisionBaseUrl(),
                "visionKeyConfigured", agentConfig.isVisionConfigured()
        );
    }

    /** 留空表示不修改该项，保存后立即生效 */
    @PutMapping("/config")
    public Map<String, Object> updateConfig(@RequestBody ConfigRequest request) {
        String key = request.getApiKey() == null ? "" : request.getApiKey().trim();
        String model = request.getModel() == null ? "" : request.getModel().trim();
        String baseUrl = request.getBaseUrl() == null ? "" : request.getBaseUrl().trim();
        String visionModel = request.getVisionModel() == null ? "" : request.getVisionModel().trim();
        String visionBaseUrl = request.getVisionBaseUrl() == null ? "" : request.getVisionBaseUrl().trim();
        String visionKey = request.getVisionApiKey() == null ? "" : request.getVisionApiKey().trim();
        // 前端回传的掩码原值视为未修改
        if (key.contains("*")) {
            key = "";
        }
        if (visionKey.contains("*")) {
            visionKey = "";
        }
        if (key.isEmpty() && model.isEmpty() && baseUrl.isEmpty()
                && visionModel.isEmpty() && visionBaseUrl.isEmpty() && visionKey.isEmpty()) {
            return Map.of("success", false, "message", "API Key、模型与接口地址至少填写一项");
        }
        if (!baseUrl.isEmpty() && !baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) {
            return Map.of("success", false, "message", "接口地址必须以 http:// 或 https:// 开头");
        }
        if (!visionBaseUrl.isEmpty()
                && !visionBaseUrl.startsWith("http://") && !visionBaseUrl.startsWith("https://")) {
            return Map.of("success", false, "message", "视觉模型接口地址必须以 http:// 或 https:// 开头");
        }
        agentConfig.update(
                key.isEmpty() ? null : key,
                model.isEmpty() ? null : model,
                baseUrl.isEmpty() ? null : baseUrl);
        agentConfig.updateVision(
                visionKey.isEmpty() ? null : visionKey,
                visionModel.isEmpty() ? null : visionModel,
                visionBaseUrl.isEmpty() ? null : visionBaseUrl);
        return Map.of(
                "success", true,
                "message", "配置已更新",
                "apiKey", mask(agentConfig.getApiKey()),
                "configured", agentChatService.isConfigured(),
                "model", agentConfig.getModel(),
                "baseUrl", agentConfig.getBaseUrl(),
                "visionModel", agentConfig.getVisionModel(),
                "visionBaseUrl", agentConfig.getVisionBaseUrl(),
                "visionKeyConfigured", agentConfig.isVisionConfigured()
        );
    }

    private String mask(String key) {
        if (key == null || key.isEmpty()) {
            return "";
        }
        if (key.length() <= 8) {
            return "****";
        }
        return key.substring(0, 4) + "****" + key.substring(key.length() - 4);
    }

    /** threshold 与搜索页当前档位保持一致 */
    @PostMapping("/chat")
    public AgentReply chat(@RequestBody ChatRequest request) {
        try {
            return agentChatService.chat(request.getMessage(), request.getThreshold());
        } catch (IllegalStateException e) {
            // 未配置 Key / 模型调用失败，降级为一条普通回复
            return new AgentReply(e.getMessage(), null, Map.of());
        }
    }

    /**
     * 流式对话（SSE）：token 事件推文本增量，done 事件推完整结构化回复。
     * 事件数据统一用 JSON 字符串，避免换行破坏 SSE 分帧。
     */
    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chatStream(@RequestBody ChatRequest request) {
        SseEmitter emitter = new SseEmitter(180_000L);
        ObjectMapper mapper = new ObjectMapper();
        emitter.onTimeout(emitter::complete);
        emitter.onError(e -> emitter.complete());

        agentChatService.chatStream(request.getMessage(), request.getThreshold(),
                new AgentChatService.StreamHandler() {
                    @Override
                    public void onToken(String token) {
                        try {
                            emitter.send(SseEmitter.event().name("token").data(mapper.writeValueAsString(token)));
                        } catch (Exception e) {
                            log.debug("SSE token 推送失败（客户端可能已断开）: {}", e.getMessage());
                        }
                    }

                    @Override
                    public void onDone(AgentReply reply) {
                        try {
                            emitter.send(SseEmitter.event().name("done").data(mapper.writeValueAsString(reply)));
                            emitter.complete();
                        } catch (Exception e) {
                            log.debug("SSE done 推送失败: {}", e.getMessage());
                            emitter.completeWithError(e);
                        }
                    }

                    @Override
                    public void onError(Throwable error) {
                        try {
                            String msg = error.getMessage() == null ? "对话失败" : error.getMessage();
                            emitter.send(SseEmitter.event().name("error").data(mapper.writeValueAsString(msg)));
                            emitter.complete();
                        } catch (Exception e) {
                            emitter.completeWithError(error);
                        }
                    }
                });
        return emitter;
    }

    @GetMapping("/history")
    public List<ChatHistoryItem> history() {
        return agentChatService.getHistory();
    }

    /** 立即返回任务 ID，前端轮询 progress */
    @PostMapping("/tag")
    public Map<String, Object> startTag(
            @RequestParam String label,
            @RequestParam(required = false) Double threshold,
            @RequestParam(required = false) String range) {
        try {
            double t = threshold != null ? threshold : clipProperties.getTextSimilarityThreshold();
            return agentTagService.start(label, t, range);
        } catch (IllegalStateException | IllegalArgumentException e) {
            return Map.of("status", "failed", "message", e.getMessage(), "total", 0);
        }
    }

    @GetMapping("/tag/progress")
    public Map<String, Object> tagProgress(@RequestParam String taskId) {
        return agentTagService.progress(taskId);
    }

    @DeleteMapping("/tag")
    public String cancelTag(@RequestParam String taskId) {
        agentTagService.cancel(taskId);
        return "已取消";
    }

    @DeleteMapping("/history")
    public String clearHistory() {
        agentChatService.clearHistory();
        return "对话已清空";
    }

    @Data
    public static class ChatRequest {
        private String message;
        private Double threshold;
    }

    @Data
    public static class ConfigRequest {
        private String apiKey;
        /** 如 glm-4-flash、deepseek-chat、gpt-4o-mini */
        private String model;
        /** OpenAI 兼容地址，如 https://api.deepseek.com/v1 */
        private String baseUrl;
        private String visionModel;
        private String visionBaseUrl;
        /** 留空则与对话共用 agent.api-key */
        private String visionApiKey;
    }
}
