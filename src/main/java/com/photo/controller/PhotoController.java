package com.photo.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.photo.common.Result;
import com.photo.dto.BatchPhotoIdsRequest;
import com.photo.dto.RenamePhotoRequest;
import com.photo.entity.Photo;
import com.photo.mapper.PhotoMapper;
import com.photo.service.AgentChatService;
import com.photo.service.OcrTaskService;
import com.photo.service.PhotoIndexService;
import com.photo.service.PhotoService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/photos")
@RequiredArgsConstructor
public class PhotoController {

    private final PhotoService photoService;
    private final PhotoMapper photoMapper;
    private final OcrTaskService ocrTaskService;
    private final PhotoIndexService photoIndexService;
    private final AgentChatService agentChatService;

    /** 清空照片、向量、标签与对话记录，磁盘文件保留 */
    @PostMapping("/reset")
    public Map<String, Object> resetAll() {
        photoService.resetAll();
        agentChatService.clearHistory();
        return Map.of("success", true, "message", "数据已重置");
    }

    /** 只做入库与 EXIF，向量与 OCR 交给后台队列；ocr=false 时跳过 OCR */
    @PostMapping("/scan")
    public String scan(@RequestParam String path,
                       @RequestParam(defaultValue = "true") boolean ocr) {
        int count = photoService.scanFolder(path, ocr);
        return "新增 " + count + " 张图片，正在后台建立索引" + (ocr ? "与 OCR 识别" : "");
    }

    @GetMapping
    public Page<Photo> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "takenAt") String sort,
            @RequestParam(required = false) Integer recentDays) {
        return photoService.pagePhotos(page, size, sort, recentDays);
    }

    /** 不分页 */
    @GetMapping("/all")
    public List<Photo> all() {
        return photoService.listAll();
    }


    @GetMapping("/{id}/raw")
    public ResponseEntity<Resource> getPhotoRaw(@PathVariable Long id) throws Exception {
        Photo photo = photoMapper.selectById(id);
        if (photo == null) return ResponseEntity.notFound().build();

        File file = new File(photo.getFilePath());
        if (!file.exists()) return ResponseEntity.notFound().build();

        String contentType = file.getName().toLowerCase().endsWith(".png") ? "image/png" : "image/jpeg";
        return ResponseEntity.ok()
                .header("Content-Type", contentType)
                .body(new FileSystemResource(file));
    }


    @PostMapping("/scan-and-list")
    public Map<String, Object> scanAndList(
            @RequestParam String path,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "true") boolean ocr) {

        int newCount = photoService.scanFolder(path, ocr);

        LambdaQueryWrapper<Photo> wrapper = new LambdaQueryWrapper<>();
        wrapper.likeRight(Photo::getFilePath, path);
        wrapper.orderByDesc(Photo::getImportTime);

        Page<Photo> result = photoMapper.selectPage(new Page<>(page, size), wrapper);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("records", result.getRecords());
        resp.put("total", result.getTotal());
        resp.put("size", result.getSize());
        resp.put("current", result.getCurrent());
        resp.put("pages", result.getPages());
        resp.put("newCount", newCount);
        resp.put("message", "新增 " + newCount + " 张图片，正在后台建立索引"
                + (ocr ? "与 OCR 识别" : ""));
        return resp;
    }

    /** 供前端进度条轮询 */
    @GetMapping("/ocr-progress")
    public Map<String, Object> ocrProgress() {
        return ocrTaskService.progress();
    }

    /** 向量索引与 OCR 各自的进度 */
    @GetMapping("/index-progress")
    public Map<String, Object> indexProgress() {
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("vector", photoIndexService.progress());
        resp.put("ocr", ocrTaskService.progress());
        return resp;
    }

    /** 清理文件已被删除或移动的记录 */
    @PostMapping("/clean-missing")
    public String cleanMissing() {
        int removed = photoService.cleanMissing();
        return "已清理 " + removed + " 张失效照片";
    }

    /** 连带磁盘文件、向量、标签关系 */
    @DeleteMapping("/{photoId}")
    public String deletePhoto(@PathVariable Long photoId) {
        photoService.deletePhoto(photoId);
        return "照片已删除";
    }

    /** 重命名磁盘文件并同步记录，不移动目录 */
    @PutMapping("/{photoId}/rename")
    public Result<Photo> renamePhoto(@PathVariable Long photoId,
                                     @RequestBody RenamePhotoRequest request) {
        try {
            return Result.success(photoService.renamePhoto(photoId, request.getNewFileName()));
        } catch (RuntimeException e) {
            return Result.fail(e.getMessage());
        }
    }

    /** 移出图库（不再列表与搜索），磁盘文件保留 */
    @PostMapping("/unscan")
    public Map<String, Object> unscanPhotos(@RequestBody BatchPhotoIdsRequest request) {
        List<Long> ids = request.getPhotoIds();
        if (ids == null || ids.isEmpty()) {
            Map<String, Object> empty = new LinkedHashMap<>();
            empty.put("unscanCount", 0);
            empty.put("failed", List.of());
            return empty;
        }
        return photoService.unscanPhotos(ids);
    }

    @DeleteMapping
    public Map<String, Object> deletePhotos(@RequestBody BatchPhotoIdsRequest request) {
        List<Long> ids = request.getPhotoIds();
        if (ids == null || ids.isEmpty()) {
            Map<String, Object> empty = new LinkedHashMap<>();
            empty.put("deletedCount", 0);
            empty.put("failed", List.of());
            return empty;
        }
        return photoService.deletePhotos(ids);
    }
}