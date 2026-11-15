package com.photo.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.photo.entity.Photo;
import com.photo.entity.Tag;
import com.photo.mapper.PhotoMapper;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * Agent 打标：CLIP 粗筛候选 → 视觉模型识别细分标签 → 建标签并打标。
 * 耗时长，接口只建任务立即返回，前端轮询进度。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AgentTagService {

    private final ClipService clipService;
    private final VectorService vectorService;
    private final PhotoMapper photoMapper;
    private final TagService tagService;
    private final AgentRuntimeConfig agentConfig;

    private final ObjectMapper objectMapper = new ObjectMapper();

    /** 图片压到长边 768，控制请求体积与耗时 */
    private static final int MAX_SIDE = 768;

    /** 过高容易触发接口限流 */
    private static final int CONCURRENCY = 3;

    private final RestTemplate visionTemplate = buildTemplate();

    private static RestTemplate buildTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(60000);
        return new RestTemplate(factory);
    }

    private final ExecutorService pool = Executors.newFixedThreadPool(CONCURRENCY, r -> {
        Thread t = new Thread(r, "agent-vision-" + r.hashCode());
        t.setDaemon(true);
        return t;
    });

    private final Map<String, TagTask> tasks = new ConcurrentHashMap<>();
    private static final int MAX_TASKS = 20;

    public static class TagTask {
        public String id;
        public String coarseLabel;
        public String status = "running";  // running / done / failed
        public int total;
        public final AtomicInteger processed = new AtomicInteger();
        public final AtomicInteger tagged = new AtomicInteger();
        public final AtomicInteger failed = new AtomicInteger();
        public final Map<String, Integer> labels = new ConcurrentHashMap<>();
        public String message = "";
        /** last_hour / today / last_24h / last_7d / all */
        public String range = TagTimeRange.ALL;
        public volatile String lastError = "";
        public long createdAt = System.currentTimeMillis();
        /** 前端关闭面板或重新发起时中断 */
        public volatile boolean cancelled = false;
        /** 鉴权失败/模型不存在等，中止整批避免逐张重试 */
        public volatile boolean fatal = false;
    }

    /**
     * 建任务并立即返回。
     *
     * @param threshold CLIP 相似度门槛（跟随搜索页档位）
     * @param range     只处理该范围内导入的照片，避免重复识别旧照片；all 或空表示全库
     */
    public Map<String, Object> start(String coarseLabel, double threshold, String range) {
        String label = coarseLabel == null ? "" : coarseLabel.trim();
        if (label.isEmpty()) {
            throw new IllegalArgumentException("标签名不能为空");
        }
        if (!isConfigured()) {
            throw new IllegalStateException("未配置视觉模型 API Key，请在「设置」页填写后重试");
        }
        float[] labelVec = clipService.encodeText(label);
        if (labelVec == null) {
            throw new IllegalStateException("CLIP 编码失败，请确认 CLIP 服务已启动");
        }

        // 全库打分后按阈值过滤，再按导入时间裁剪
        LocalDateTime cutoff = TagTimeRange.cutoff(range);
        Set<Long> importedInRange = TagTimeRange.importedIds(photoMapper, cutoff);
        List<Long> candidates = vectorService.scoreAll(labelVec).stream()
                .filter(e -> e.getValue() >= threshold)
                .filter(e -> importedInRange == null || importedInRange.contains(e.getKey()))
                .sorted(Map.Entry.<Long, Float>comparingByValue().reversed())
                .map(Map.Entry::getKey)
                .collect(Collectors.toList());

        trimTasks();
        TagTask task = new TagTask();
        task.id = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        task.coarseLabel = label;
        task.range = TagTimeRange.normalize(range);
        task.total = candidates.size();
        tasks.put(task.id, task);

        if (candidates.isEmpty()) {
            task.status = "done";
            String scope = cutoff == null ? "" : "在" + TagTimeRange.describe(range) + "导入的照片中，";
            task.message = scope + "没有找到与「" + label + "」相符的照片";
            return progress(task.id);
        }

        pool.execute(() -> run(task, candidates));
        log.info("打标任务 {} 已启动: 粗标签='{}', 范围={}, 候选 {} 张",
                task.id, label, task.range, candidates.size());
        return progress(task.id);
    }

    /** 任务不存在时返回 failed，避免前端轮询报错 */
    public Map<String, Object> progress(String taskId) {
        TagTask task = taskId == null ? null : tasks.get(taskId);
        Map<String, Object> result = new LinkedHashMap<>();
        if (task == null) {
            result.put("taskId", taskId);
            result.put("status", "failed");
            result.put("message", "任务不存在或已过期");
            result.put("total", 0);
            result.put("processed", 0);
            result.put("tagged", 0);
            result.put("failed", 0);
            result.put("labels", Map.of());
            return result;
        }
        result.put("taskId", task.id);
        result.put("status", task.status);
        result.put("label", task.coarseLabel);
        result.put("range", task.range);
        result.put("rangeText", TagTimeRange.describe(task.range));
        result.put("total", task.total);
        result.put("processed", task.processed.get());
        result.put("tagged", task.tagged.get());
        result.put("failed", task.failed.get());
        result.put("labels", new LinkedHashMap<>(task.labels));
        result.put("lastError", task.lastError);
        result.put("message", task.message);
        return result;
    }

    public void cancel(String taskId) {
        TagTask task = taskId == null ? null : tasks.get(taskId);
        if (task != null) {
            task.cancelled = true;
        }
    }

    private void run(TagTask task, List<Long> candidates) {
        List<CompletableFuture<Void>> futures = new ArrayList<>();
        for (Long photoId : candidates) {
            futures.add(CompletableFuture.runAsync(() -> processOne(task, photoId), pool));
        }
        try {
            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
        } catch (Exception e) {
            log.warn("打标任务 {} 执行异常: {}", task.id, e.toString());
        }
        task.status = "done";
        if (task.fatal) {
            task.message = "任务已中止：" + task.lastError;
        } else if (task.cancelled) {
            task.message = "任务已取消";
        } else {
            task.message = buildSummary(task);
        }
        log.info("打标任务 {} 完成: {} / {} 张，生成标签 {}", task.id,
                task.tagged.get(), task.total, task.labels);
    }

    private String buildSummary(TagTask task) {
        StringBuilder sb = new StringBuilder();
        if (!TagTimeRange.ALL.equals(task.range)) {
            sb.append("【").append(TagTimeRange.describe(task.range)).append("】");
        }
        sb.append("共处理 ").append(task.processed.get()).append(" 张");
        sb.append("，打标 ").append(task.tagged.get()).append(" 张");
        if (task.failed.get() > 0) {
            sb.append("，失败 ").append(task.failed.get()).append(" 张");
        }
        if (!task.labels.isEmpty()) {
            sb.append("；识别出：");
            sb.append(task.labels.entrySet().stream()
                    .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                    .map(e -> e.getKey() + "（" + e.getValue() + "张）")
                    .collect(Collectors.joining("、")));
        }
        return sb.toString();
    }

    private void processOne(TagTask task, Long photoId) {
        if (task.cancelled) {
            return;
        }
        try {
            Photo photo = photoMapper.selectById(photoId);
            if (photo == null || photo.getFilePath() == null) {
                task.failed.incrementAndGet();
                return;
            }
            File file = new File(photo.getFilePath());
            if (!file.exists()) {
                task.failed.incrementAndGet();
                return;
            }

            String detailed = identify(file, task.coarseLabel);
            if (detailed == null || detailed.isBlank()) {
                return; // 模型判定不属于该粗标签或无法识别
            }
            Tag tag = tagService.createTag(detailed, "auto");
            if (tagService.addTagToPhoto(photoId, tag.getId())) {
                task.tagged.incrementAndGet();
                task.labels.merge(detailed, 1, Integer::sum);
            }
        } catch (HttpStatusCodeException e) {
            // 鉴权失败/模型不存在/格式不支持，整批重试没有意义
            task.failed.incrementAndGet();
            task.lastError = describeHttpError(e);
            task.fatal = true;
            task.cancelled = true;
            log.warn("打标失败 photoId={}: {}", photoId, task.lastError);
        } catch (Throwable e) {
            task.failed.incrementAndGet();
            task.lastError = e.getClass().getSimpleName() + ": " + e.getMessage();
            log.warn("打标失败 photoId={}: {}", photoId, e.toString());
        } finally {
            task.processed.incrementAndGet();
        }
    }

    /**
     * 调用视觉模型识别细分标签。
     *
     * @return 不属于粗标签或无法识别时返回 null
     */
    private String identify(File file, String coarseLabel) throws IOException {
        String dataUri = toDataUri(file);
        if (dataUri == null) {
            throw new IOException("图片无法解码");
        }

        String prompt = "你是图像识别助手。判断图片主体是否属于「" + coarseLabel + "」。\n"
                + "如果属于，给出最具体的中文细分名称（如犬种、品牌、型号、具体景点名），长度 2~10 个字；\n"
                + "如果不属于或无法判断，match 为 false。\n"
                + "只输出 JSON，不要任何解释：{\"match\":true,\"label\":\"金毛\"}";

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", agentConfig.getVisionModel());
        body.put("temperature", 0.1);
        body.put("messages", List.of(Map.of(
                "role", "user",
                "content", List.of(
                        Map.of("type", "text", "text", prompt),
                        Map.of("type", "image_url", "image_url", Map.of("url", dataUri))))));

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(agentConfig.getVisionApiKey());
        HttpEntity<Map<String, Object>> entity = new HttpEntity<>(body, headers);

        String url = normalizeBaseUrl(agentConfig.getVisionBaseUrl()) + "chat/completions";
        String raw = visionTemplate.postForObject(url, entity, String.class);
        return parseLabel(raw);
    }

    /** 只取响应体里对用户有用的部分，避免整段刷屏 */
    private String describeHttpError(HttpStatusCodeException e) {
        String body = e.getResponseBodyAsString();
        if (body != null && body.length() > 240) {
            body = body.substring(0, 240) + "...";
        }
        return "视觉模型调用失败（HTTP " + e.getStatusCode().value() + "）: " + body;
    }

    /** content 可能是字符串，也可能是数组（多模态模型常见），两种都要兼容 */
    private String parseLabel(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(raw);
            JsonNode content = root.path("choices").path(0).path("message").path("content");
            String text;
            if (content.isArray()) {
                StringBuilder sb = new StringBuilder();
                content.forEach(node -> sb.append(node.path("text").asText("")));
                text = sb.toString();
            } else {
                text = content.asText("");
            }
            int start = text.indexOf('{');
            int end = text.lastIndexOf('}');
            if (start < 0 || end <= start) {
                return null;
            }
            JsonNode json = objectMapper.readTree(text.substring(start, end + 1));
            if (!json.path("match").asBoolean(false)) {
                return null;
            }
            return sanitize(json.path("label").asText(""));
        } catch (Exception e) {
            log.warn("视觉模型回复解析失败: {}", e.toString());
            return null;
        }
    }

    private String sanitize(String label) {
        if (label == null) {
            return null;
        }
        String s = label.trim()
                .replaceAll("^[\"'“”‘’《「『]+|[\"'“”‘’》」』]+$", "")
                .replaceAll("[\\r\\n\\t]", " ")
                .replaceAll("\\s{2,}", " ")
                .trim();
        if (s.isEmpty() || s.length() > 20) {
            return null;
        }
        return s;
    }

    /** 长边不超过 MAX_SIDE 的 JPEG data URI；无法解码返回 null */
    private String toDataUri(File file) {
        try {
            BufferedImage src = ImageIO.read(file);
            if (src == null) {
                return null;
            }
            int w = src.getWidth();
            int h = src.getHeight();
            double scale = Math.min(1.0, (double) MAX_SIDE / Math.max(w, h));
            BufferedImage target = src;
            if (scale < 1.0) {
                int nw = Math.max(1, (int) Math.round(w * scale));
                int nh = Math.max(1, (int) Math.round(h * scale));
                BufferedImage scaled = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
                Graphics2D g = scaled.createGraphics();
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                        RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(src, 0, 0, nw, nh, null);
                g.dispose();
                target = scaled;
            } else if (src.getType() != BufferedImage.TYPE_INT_RGB) {
                BufferedImage rgb = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
                Graphics2D g = rgb.createGraphics();
                g.drawImage(src, 0, 0, null);
                g.dispose();
                target = rgb;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(target, "jpg", out);
            return "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
        } catch (Exception e) {
            log.warn("图片编码失败 {}: {}", file.getName(), e.toString());
            return null;
        }
    }

    private boolean isConfigured() {
        return agentConfig.isVisionConfigured();
    }

    private String normalizeBaseUrl(String baseUrl) {
        String url = baseUrl == null ? "" : baseUrl.trim();
        return url.endsWith("/") ? url : url + "/";
    }

    /** 避免任务表无限增长 */
    private void trimTasks() {
        if (tasks.size() < MAX_TASKS) {
            return;
        }
        tasks.values().stream()
                .sorted(Comparator.comparingLong(t -> t.createdAt))
                .limit(tasks.size() - MAX_TASKS + 1)
                .forEach(t -> tasks.remove(t.id));
    }

    @PreDestroy
    public void shutdown() {
        pool.shutdown();
        try {
            if (!pool.awaitTermination(3, TimeUnit.SECONDS)) {
                pool.shutdownNow();
            }
        } catch (InterruptedException e) {
            pool.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
