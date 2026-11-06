package com.photo.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.photo.dto.AgentReply;
import com.photo.dto.ChatHistoryItem;
import com.photo.entity.AgentChatRecord;
import com.photo.entity.Photo;
import com.photo.mapper.AgentChatRecordMapper;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import dev.langchain4j.service.AiServices;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

import static com.photo.service.AgentDefinition.AgentAssistant;
import static com.photo.service.AgentDefinition.AgentTools;

/**
 * Agent 编排：模型 + 记忆 + 工具。聊天历史持久化到 SQLite，重启后恢复。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AgentChatService {

    /** 展示用历史保留条数 */
    public static final int HISTORY_MAX = 50;

    public static final int MEMORY_MAX = 20;

    private final AgentRuntimeConfig agentConfig;
    private final AgentTools agentTools;
    private final AgentChatRecordMapper historyMapper;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final MessageWindowChatMemory memory = MessageWindowChatMemory.withMaxMessages(MEMORY_MAX);

    private final List<ChatHistoryItem> history = new ArrayList<>();

    private volatile AgentAssistant assistant;

    private String builtWithKey;

    @PostConstruct
    public void init() {
        try {
            List<AgentChatRecord> recent = historyMapper.selectList(
                    new LambdaQueryWrapper<AgentChatRecord>()
                            .orderByDesc(AgentChatRecord::getId)
                            .last("LIMIT " + HISTORY_MAX));
            Collections.reverse(recent);
            for (AgentChatRecord record : recent) {
                history.add(new ChatHistoryItem(record.getRole(), record.getContent()));
            }
            int from = Math.max(0, recent.size() - MEMORY_MAX);
            for (int i = from; i < recent.size(); i++) {
                AgentChatRecord record = recent.get(i);
                memory.add(toChatMessage(record));
            }
            log.info("Agent 历史已恢复: 展示 {} 条，记忆 {} 条", history.size(), memory.messages().size());
        } catch (Exception e) {
            log.warn("Agent 历史恢复失败（首次启动可忽略）: {}", e.getMessage());
        }
    }

    public boolean isConfigured() {
        return agentConfig.getApiKey() != null && !agentConfig.getApiKey().isBlank();
    }

    /** LLM + 工具循环，返回结构化回复；图片由前端搜索页展示 */
    public AgentReply chat(String message, Double threshold) {
        prepare(threshold);
        String raw;
        try {
            raw = assistant().chat(message);
        } catch (Exception e) {
            log.error("Agent 对话失败", e);
            throw new IllegalStateException("模型调用失败：" + e.getMessage());
        } finally {
            AgentTools.clearCurrentThreshold();
        }
        log.info("Agent 原始回复: {}", raw);
        AgentReply reply = completeReply(raw);
        record(message, reply.getText());
        return reply;
    }

    /**
     * 对外仍是 SSE，实际是「非流式调用 + 分片回放」。
     * langchain4j 1.0.1 流式与工具组合有缺陷：模型二次调用工具会抛 ToolExecutor 为 null 的 NPE，
     * 异常被 SSE 监听器吞掉，前端就永远停在「思考中」。非流式下工具 ThreadLocal 与调用同线程。
     */
    public void chatStream(String message, Double threshold, StreamHandler handler) {
        if (!isConfigured()) {
            handler.onError(new IllegalStateException("未配置 API Key，请在「设置」页填入后重试"));
            return;
        }
        CompletableFuture.runAsync(() -> {
            try {
                prepare(threshold);
                String raw = assistant().chat(message);
                log.info("Agent 原始回复: {}", raw);
                AgentReply reply = completeReply(raw);
                String text = reply.getText() == null ? "" : reply.getText();
                int step = 12;
                int sent = 0;
                while (sent < text.length()) {
                    int end = Math.min(text.length(), sent + step);
                    handler.onToken(text.substring(sent, end));
                    sent = end;
                    Thread.sleep(40);
                }
                record(message, text);
                handler.onDone(reply);
            } catch (Exception e) {
                log.error("Agent 对话失败", e);
                String msg = e.getMessage() == null ? "对话失败" : e.getMessage();
                handler.onError(new IllegalStateException("模型调用失败：" + msg));
            } finally {
                AgentTools.clearCurrentThreshold();
            }
        });
    }

    public List<ChatHistoryItem> getHistory() {
        return List.copyOf(history);
    }

    public void clearHistory() {
        memory.clear();
        history.clear();
        try {
            historyMapper.delete(new LambdaQueryWrapper<AgentChatRecord>());
        } catch (Exception e) {
            log.warn("清空 Agent 历史失败: {}", e.getMessage());
        }
    }

    public interface StreamHandler {
        void onToken(String token);

        void onDone(AgentReply reply);

        void onError(Throwable error);
    }

    private void prepare(Double threshold) {
        if (!isConfigured()) {
            throw new IllegalStateException("未配置对话模型 API Key，请在「设置」页填入后重试");
        }
        AgentTools.consumeLastSearch();
        AgentTools.consumeLastTagEstimate();
        AgentTools.setCurrentThreshold(threshold);
    }

    /** 解析回复 + 工具兜底，得到最终动作 */
    private AgentReply completeReply(String raw) {
        AgentReply reply = parseReply(raw);
        List<Photo> photos = AgentTools.consumeLastSearch();
        String lastQuery = AgentTools.consumeLastQuery();
        List<Long> lastTagIds = AgentTools.consumeLastTagIds();
        if (!photos.isEmpty()) {
            // 模型经常不按 JSON 输出 action，只要搜索工具执行过就补上，保证前端能跳转
            String action = reply.getAction();
            if (action == null || action.isBlank()) {
                Map<String, Object> p = new java.util.HashMap<>(
                        reply.getParams() == null ? Map.of() : reply.getParams());
                p.put("q", lastQuery);
                if (!lastTagIds.isEmpty()) {
                    p.put("tagIds", lastTagIds);
                }
                reply.setAction("search");
                reply.setParams(p);
            } else if ("search".equals(action)) {
                Map<String, Object> p = new java.util.HashMap<>(
                        reply.getParams() == null ? Map.of() : reply.getParams());
                if (p.get("q") == null) {
                    p.put("q", lastQuery);
                }
                if (!lastTagIds.isEmpty() && p.get("tagIds") == null) {
                    p.put("tagIds", lastTagIds);
                }
                reply.setParams(p);
            }
        }

        AgentTools.TagEstimate estimate = AgentTools.consumeLastTagEstimate();
        if (estimate != null) {
            String action = reply.getAction();
            Map<String, Object> p = new java.util.HashMap<>(
                    reply.getParams() == null ? Map.of() : reply.getParams());
            if ((action == null || action.isBlank()) && estimate.count > 0) {
                reply.setAction("tag");
                action = "tag";
            }
            if ("tag".equals(action)) {
                if (p.get("label") == null) {
                    p.put("label", estimate.label);
                }
                if (p.get("count") == null) {
                    p.put("count", estimate.count);
                }
                // 以工具实际使用的范围为准，避免模型漏传导致又变成全库
                if (p.get("range") == null) {
                    p.put("range", estimate.range);
                }
                reply.setParams(p);
            }
        }
        return reply;
    }

    private void record(String userMessage, String agentText) {
        try {
            insert("user", userMessage);
            insert("agent", agentText);
            history.add(new ChatHistoryItem("user", userMessage));
            history.add(new ChatHistoryItem("agent", agentText));
            if (history.size() > HISTORY_MAX) {
                history.subList(0, history.size() - HISTORY_MAX).clear();
            }
            Long count = historyMapper.selectCount(new LambdaQueryWrapper<>());
            long overflow = count - HISTORY_MAX;
            if (overflow > 0) {
                List<AgentChatRecord> old = historyMapper.selectList(
                        new LambdaQueryWrapper<AgentChatRecord>()
                                .orderByAsc(AgentChatRecord::getId)
                                .last("LIMIT " + overflow));
                if (!old.isEmpty()) {
                    List<Long> ids = old.stream().map(AgentChatRecord::getId).collect(Collectors.toList());
                    historyMapper.deleteBatchIds(ids);
                }
            }
        } catch (Exception e) {
            log.warn("保存 Agent 聊天记录失败: {}", e.getMessage());
        }
    }

    private void insert(String role, String content) {
        AgentChatRecord record = new AgentChatRecord();
        record.setRole(role);
        record.setContent(content == null ? "" : content);
        record.setCreatedAt(LocalDateTime.now());
        historyMapper.insert(record);
    }

    private ChatMessage toChatMessage(AgentChatRecord record) {
        String content = record.getContent() == null ? "" : record.getContent();
        return "user".equals(record.getRole())
                ? UserMessage.from(content)
                : AiMessage.from(content);
    }

    /**
     * 解析约定的 JSON {text, action, params}，容忍 markdown 包裹与前后杂字；
     * 解析失败降级为纯文本回复。
     */
    private AgentReply parseReply(String raw) {
        if (raw == null || raw.isBlank()) {
            return new AgentReply("（模型返回为空，请重试）", null, Map.of());
        }
        try {
            String s = raw.trim();
            if (s.startsWith("```")) {
                s = s.replaceAll("^```(json)?\\s*", "").replaceAll("\\s*```$", "").trim();
            }
            // 模型常在 JSON 前后夹带说明文字
            int start = s.indexOf('{');
            int end = s.lastIndexOf('}');
            if (start >= 0 && end > start) {
                s = s.substring(start, end + 1);
            }
            JsonNode node = objectMapper.readTree(s);
            String text = node.path("text").asText("");
            String action = node.hasNonNull("action") && !node.get("action").isNull()
                    ? node.get("action").asText() : null;
            @SuppressWarnings("unchecked")
            Map<String, Object> params = objectMapper.convertValue(
                    node.path("params"), Map.class);
            return new AgentReply(text, action, params == null ? Map.of() : params);
        } catch (Exception e) {
            log.warn("Agent 回复 JSON 解析失败，降级为纯文本: {}", raw);
            return new AgentReply(raw, null, Map.of());
        }
    }

    /** Key/模型/地址变更时重建，同时挂载普通与流式模型 */
    private AgentAssistant assistant() {
        String currentKey = agentConfig.getApiKey();
        String currentModel = agentConfig.getModel();
        String currentBaseUrl = agentConfig.getBaseUrl();
        String signature = currentKey + "|" + currentModel + "|" + currentBaseUrl;
        AgentAssistant a = assistant;
        if (a == null || !Objects.equals(signature, builtWithKey)) {
            synchronized (this) {
                if (a == null || !Objects.equals(signature, builtWithKey)) {
                    ChatModel model = OpenAiChatModel.builder()
                            .baseUrl(currentBaseUrl)
                            .apiKey(currentKey)
                            .modelName(currentModel)
                            .temperature(0.3)
                            .timeout(Duration.ofSeconds(90))
                            .build();
                    StreamingChatModel streamingModel = OpenAiStreamingChatModel.builder()
                            .baseUrl(currentBaseUrl)
                            .apiKey(currentKey)
                            .modelName(currentModel)
                            .temperature(0.3)
                            .timeout(Duration.ofSeconds(90))
                            .build();
                    a = AiServices.builder(AgentAssistant.class)
                            .chatModel(model)
                            .streamingChatModel(streamingModel)
                            .chatMemory(memory)
                            .tools(agentTools)
                            .build();
                    assistant = a;
                    builtWithKey = signature;
                }
            }
        }
        return assistant;
    }
}
