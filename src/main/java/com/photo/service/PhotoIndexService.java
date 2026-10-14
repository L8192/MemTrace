package com.photo.service;

import com.photo.config.DatabaseMigration;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.DependsOn;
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
 * 照片向量索引队列：以数据库为队列，定时领取 photos.vector_status = 'pending' 的照片。
 * 状态都在库里，重启可续跑；有界队列满时由调度线程自己执行，不丢任务；失败累计 MAX_RETRY 次置 failed。
 * CLIP 是外部 HTTP 服务，探测不可用时整轮不领任务，避免服务没起来时把整批照片误判为失败。
 */
@Slf4j
@Service
@DependsOn("databaseMigration") // 先补列（vector_status 等）再恢复队列状态
@RequiredArgsConstructor
public class PhotoIndexService {

    private static final int MAX_RETRY = 3;

    private final ClipService clipService;
    private final VectorService vectorService;
    private final JdbcTemplate jdbcTemplate;

    @Value("${clip.pool-size:4}")
    private int poolSize;

    @Value("${clip.queue-capacity:20}")
    private int queueCapacity;

    @Value("${clip.batch-size:10}")
    private int batchSize;

    @Value("${clip.poll-interval-ms:5000}")
    private long pollIntervalMs;

    private ThreadPoolExecutor executor;

    /** 避免每轮都刷日志 */
    private volatile boolean unavailableLogged = false;

    @PostConstruct
    public void init() {
        int size = Math.max(1, poolSize);
        AtomicInteger seq = new AtomicInteger(1);
        executor = new ThreadPoolExecutor(
                size, size,
                0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(Math.max(1, queueCapacity)),
                r -> {
                    Thread t = new Thread(r, "clip-worker-" + seq.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                },
                // 队列满时让调度线程自己执行，避免拒绝策略丢任务
                new ThreadPoolExecutor.CallerRunsPolicy());

        // 进程被强杀时任务会停在 processing，启动时重新排队
        int recovered = jdbcTemplate.update(
                "UPDATE photos SET vector_status = 'pending' WHERE vector_status = 'processing'");
        if (recovered > 0) {
            log.info("向量索引队列恢复：{} 张中断的照片重新入队", recovered);
        }
        log.info("向量索引队列已启动：间隔 {}ms、每批 {} 张、线程数 {}、队列容量 {}",
                pollIntervalMs, batchSize, size, queueCapacity);
    }

    /**
     * 每批取 batchSize 张，用带条件的 UPDATE 认领，避免同一张被重复索引。
     */
    @Scheduled(fixedDelayString = "${clip.poll-interval-ms:5000}")
    public void poll() {
        if (executor == null || executor.isShutdown()) {
            return;
        }
        if (!clipService.isAvailable()) {
            if (!unavailableLogged) {
                log.warn("CLIP 服务不可用，向量索引队列暂缓领取（恢复后自动继续）");
                unavailableLogged = true;
            }
            return;
        }
        if (unavailableLogged) {
            log.info("CLIP 服务已恢复，向量索引队列继续领取");
            unavailableLogged = false;
        }

        List<Map<String, Object>> rows;
        try {
            rows = jdbcTemplate.queryForList(
                    "SELECT id, file_path FROM photos WHERE vector_status = 'pending' "
                            + "ORDER BY id LIMIT " + Math.max(1, batchSize));
        } catch (Exception e) {
            log.warn("领取向量索引任务失败: {}", e.getMessage());
            return;
        }
        for (Map<String, Object> row : rows) {
            Long photoId = ((Number) row.get("id")).longValue();
            String filePath = (String) row.get("file_path");
            int claimed = jdbcTemplate.update(
                    "UPDATE photos SET vector_status = 'processing' "
                            + "WHERE id = ? AND vector_status = 'pending'",
                    photoId);
            if (claimed == 0) {
                continue;
            }
            try {
                executor.execute(() -> process(photoId, filePath));
            } catch (Exception e) {
                // 线程池已关闭等极端情况，把状态还原等下次启动继续
                jdbcTemplate.update(
                        "UPDATE photos SET vector_status = 'pending' WHERE id = ?", photoId);
                log.warn("提交向量索引任务失败: {} ({})", filePath, e.toString());
            }
        }
        if (!rows.isEmpty()) {
            log.info("向量索引队列领取 {} 张照片", rows.size());
        }
    }

    private void process(Long photoId, String filePath) {
        File file = new File(filePath);
        try {
            if (!file.exists()) {
                throw new IllegalStateException("文件不存在");
            }
            float[] vector = clipService.encodeImage(file);
            if (vector == null) {
                throw new IllegalStateException("CLIP 未返回向量");
            }
            vectorService.saveVector(photoId, vector);
            jdbcTemplate.update(
                    "UPDATE photos SET vector_status = 'done', vector_retry = 0 WHERE id = ?",
                    photoId);
            log.info("向量索引完成: {} ({} 维)", file.getName(), vector.length);
        } catch (Throwable e) {
            // 未到上限回 pending 等下一轮，达到上限置 failed
            jdbcTemplate.update(
                    "UPDATE photos SET vector_retry = COALESCE(vector_retry, 0) + 1, "
                            + "vector_status = CASE WHEN COALESCE(vector_retry, 0) + 1 >= " + MAX_RETRY
                            + " THEN 'failed' ELSE 'pending' END WHERE id = ?",
                    photoId);
            log.warn("向量索引失败: {} ({})", file.getName(), e.toString());
        }
    }

    /** 直接统计数据库状态，重启不会归零 */
    public Map<String, Object> progress() {
        int pending = count("vector_status IN ('pending', 'processing')");
        int completed = count("vector_status = 'done'");
        int failed = count("vector_status = 'failed'");
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("total", pending + completed + failed);
        map.put("completed", completed);
        map.put("failed", failed);
        map.put("pending", pending);
        map.put("active", pending > 0);
        return map;
    }

    private int count(String where) {
        Integer n = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM photos WHERE " + where, Integer.class);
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
