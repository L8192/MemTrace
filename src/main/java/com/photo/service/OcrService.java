package com.photo.service;

import io.github.lsforge.RapidOCR;
import io.github.lsforge.entity.OcrResult;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.File;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * OCR 文字识别：纯 Java 引擎（rapidocr4j，ONNXRuntime + PP-OCRv6），模型内置在 jar 内。
 * Engine 不保证并发安全，所以按线程各持一个实例；识别失败只记日志返回 null，绝不影响照片入库。
 */
@Slf4j
@Service
public class OcrService {

    /** 避免超长文本撑大数据库 */
    private static final int MAX_TEXT_LENGTH = 4000;

    @Value("${ocr.enabled:true}")
    private boolean enabled;

    private final ThreadLocal<RapidOCR> threadEngine = new ThreadLocal<>();

    /** 关闭时统一释放 */
    private final List<RapidOCR> engines = new CopyOnWriteArrayList<>();

    /**
     * @return 按行拼接的文本；未开启、无文字或识别失败时返回 null
     */
    public String extractText(File file) {
        if (!enabled || file == null) {
            return null;
        }
        try {
            OcrResult result = engine().run(file.getAbsolutePath());
            String text = result == null ? null : result.getStrRes();
            if (text == null) {
                return null;
            }
            String trimmed = text.trim();
            if (trimmed.isEmpty()) {
                return null;
            }
            return trimmed.length() > MAX_TEXT_LENGTH
                    ? trimmed.substring(0, MAX_TEXT_LENGTH)
                    : trimmed;
        } catch (Throwable e) {
            // native 库/模型加载异常也在这里兜住，OCR 不能拖垮扫描与后台任务
            log.warn("OCR 识别失败，跳过该图片: {} ({})", file.getName(), e.toString());
            return null;
        }
    }

    /** 首次创建约 3 秒 */
    private RapidOCR engine() {
        RapidOCR e = threadEngine.get();
        if (e == null) {
            e = createEngine();
            threadEngine.set(e);
            engines.add(e);
        }
        return e;
    }

    /** 串行初始化，避免多线程同时加载本地库产生竞争 */
    private synchronized RapidOCR createEngine() {
        long start = System.currentTimeMillis();
        RapidOCR created = RapidOCR.create();
        log.info("OCR 引擎初始化完成，线程 {}，耗时 {} ms",
                Thread.currentThread().getName(), System.currentTimeMillis() - start);
        return created;
    }

    @PreDestroy
    public void close() {
        for (RapidOCR e : engines) {
            try {
                e.close();
            } catch (Exception ex) {
                log.warn("OCR 引擎释放失败: {}", ex.getMessage());
            }
        }
        engines.clear();
        threadEngine.remove();
    }
}
