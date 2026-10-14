package com.photo.service;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * OCR 后台队列：以数据库为队列，定时领取待识别照片。
 * 状态都在库里，重启可续跑；有界队列满时由调度线程自己执行，不丢任务；失败累计 MAX_RETRY 次置 failed。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OcrTaskService {

    private static final int MAX_RETRY = 3;

    private final OcrService ocrService;
    private final JdbcTemplate jdbcTemplate;

    @Value("${ocr.enabled:true}")
    private boolean enabled;

    @Value("${ocr.pool-size:2}")
    private int poolSize;

    @Value("${ocr.queue-capacity:20}")
    private int queueCapacity;

    @Value("${ocr.batch-size:10}")
    private int batchSize;

    @Value("${ocr.poll-interval-ms:5000}")
    private long pollIntervalMs;

    private ThreadPoolExecutor executor;

    @PostConstruct
    public void init() {
        int size = Math.max(1, poolSize);
        AtomicInteger seq = new AtomicInteger(1);
        executor = new ThreadPoolExecutor(
                size, size,
                0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(Math.max(1, queueCapacity)),
                r -> {
                    Thread t = new Thread(r, "ocr-worker-" + seq.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                },
                // 队列满时让调度线程自己执行，避免拒绝策略丢任务
                new ThreadPoolExecutor.CallerRunsPolicy());

        // 进程被强杀时任务会停在 processing，启动时重新排队
        int recovered = jdbcTemplate.update(
                "UPDATE photos SET status = 'pending' WHERE status = 'processing'");
        if (recovered > 0) {
            log.info("OCR 队列恢复：{} 张中断的照片重新入队", recovered);
        }
        log.info("OCR 队列已启动：间隔 {}ms、每批 {} 张、线程数 {}、队列容量 {}",
                pollIntervalMs, batchSize, size, queueCapacity);
    }

    /**
     * 每批取 batchSize 张，用带条件的 UPDATE 认领，避免同一张被重复识别。
     */
    @Scheduled(fixedDelayString = "${ocr.poll-interval-ms:5000}")
    public void poll() {
        if (!enabled || executor == null || executor.isShutdown()) {
            return;
        }
        List<Map<String, Object>> rows;
        try {
            rows = jdbcTemplate.queryForList(
                    "SELECT id, file_path FROM photos WHERE status = 'pending' "
                            + "ORDER BY id LIMIT " + Math.max(1, batchSize));
        } catch (Exception e) {
            log.warn("领取 OCR 任务失败: {}", e.getMessage());
            return;
        }
        for (Map<String, Object> row : rows) {
            Long photoId = ((Number) row.get("id")).longValue();
            String filePath = (String) row.get("file_path");
            int claimed = jdbcTemplate.update(
                    "UPDATE photos SET status = 'processing' WHERE id = ? AND status = 'pending'",
                    photoId);
            if (claimed == 0) {
                continue;
            }
            try {
                executor.execute(() -> process(photoId, filePath));
            } catch (Exception e) {
                // 线程池已关闭等极端情况，把状态还原等下次启动继续
                jdbcTemplate.update("UPDATE photos SET status = 'pending' WHERE id = ?", photoId);
                log.warn("提交 OCR 任务失败: {} ({})", filePath, e.toString());
            }
        }
        if (!rows.isEmpty()) {
            log.info("OCR 队列领取 {} 张照片", rows.size());
        }
    }

    private void process(Long photoId, String filePath) {
        File file = new File(filePath);
        try {
            String text = ocrService.extractText(file);
            jdbcTemplate.update(
                    "UPDATE photos SET ocr_text = ?, status = 'done', ocr_retry = 0 WHERE id = ?",
                    text, photoId);
            if (text != null) {
                log.info("OCR 完成: {} ({} 字)", file.getName(), text.length());
            }
        } catch (Throwable e) {
            // 未到上限回 pending 等下一轮，达到上限置 failed
            jdbcTemplate.update(
                    "UPDATE photos SET ocr_retry = COALESCE(ocr_retry, 0) + 1, "
                            + "status = CASE WHEN COALESCE(ocr_retry, 0) + 1 >= " + MAX_RETRY
                            + " THEN 'failed' ELSE 'pending' END WHERE id = ?",
                    photoId);
            log.warn("OCR 任务失败: {} ({})", file.getName(), e.toString());
        }
    }

    /** 直接统计数据库状态，重启不会归零 */
    public Map<String, Object> progress() {
        int pending = count("status IN ('pending', 'processing')");
        int completed = count("status = 'done'");
        int failed = count("status = 'failed'");
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("total", pending + completed + failed);
        map.put("completed", completed);
        map.put("failed", failed);
        map.put("pending", pending);
        map.put("active", pending > 0);
        return map;
    }

    private int count(String where) {
        Integer n = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM photos WHERE " + where, Integer.class);
        return n == null ? 0 : n;
    }

    @PreDestroy
    public void shutdown() {
        if (executor != null) {
            executor.shutdown();
            try {
                if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                    executor.shutdownNow();
                }
            } catch (InterruptedException e) {
                executor.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }
}
