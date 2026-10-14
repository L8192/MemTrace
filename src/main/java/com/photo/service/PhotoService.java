package com.photo.service;

import com.drew.metadata.Metadata;
import com.drew.imaging.ImageMetadataReader;
import com.drew.metadata.exif.ExifSubIFDDirectory;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.photo.config.ClipProperties;
import com.photo.entity.Photo;
import com.photo.entity.PhotoTag;
import com.photo.entity.Tag;
import com.photo.mapper.PhotoMapper;
import com.photo.mapper.PhotoTagMapper;
import com.photo.mapper.TagMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;


@Slf4j
@Service
@RequiredArgsConstructor
public class PhotoService {

    private final PhotoMapper photoMapper;
    private final PhotoTagMapper photoTagMapper;
    private final TagMapper tagMapper;
    private final VectorService vectorService;

    public void resetAll() {
        photoTagMapper.delete(null);
        photoMapper.delete(null);
        tagMapper.delete(null);
        vectorService.clearAll();
        log.info("图库数据已重置（照片 / 向量 / 标签均已清空）");
    }

    public int scanFolder(String folderPath) {
        return scanFolder(folderPath, true);
    }

    /** 只做遍历、入库与 EXIF 提取；向量和 OCR 由各自的后台队列领取 */
    public int scanFolder(String folderPath, boolean useOcr) {
        File folder = new File(folderPath);
        if (!folder.exists() || !folder.isDirectory()) {
            throw new RuntimeException("文件夹不存在: " + folderPath);
        }
        int[] count = {0};
        collectImages(folder, count, useOcr);
        return count[0];
    }

    private void collectImages(File folder, int[] count, boolean useOcr) {
        File[] files = folder.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (file.isDirectory()) {
                collectImages(file, count, useOcr);
            } else if (isImage(file.getName())) {
                if (savePhoto(file, useOcr)) {
                    count[0]++;
                }
            }
        }
    }

    private boolean savePhoto(File file, boolean useOcr) {
        String filePath = file.getAbsolutePath();

        Long exists = photoMapper.selectCount(
                new LambdaQueryWrapper<Photo>().eq(Photo::getFilePath, filePath)
        );
        if (exists > 0) {
            return false;
        }

        Photo photo = new Photo();
        photo.setFilePath(filePath);
        photo.setFileName(file.getName());
        photo.setFileSize(file.length());
        photo.setStatus(useOcr ? "pending" : "skipped");
        photo.setImportTime(LocalDateTime.now());

        extractExif(file, photo);
        photoMapper.insert(photo);
        return true;
    }

    private void extractExif(File file, Photo photo) {
        try {
            Metadata metadata = ImageMetadataReader.readMetadata(file);
            ExifSubIFDDirectory exifDir =
                    metadata.getFirstDirectoryOfType(ExifSubIFDDirectory.class);
            if (exifDir != null) {
                Date date = exifDir.getDate(ExifSubIFDDirectory.TAG_DATETIME_ORIGINAL);
                if (date != null) {
                    photo.setTakenAt(LocalDateTime.ofInstant(
                            date.toInstant(), ZoneId.systemDefault()));
                }
                String model = exifDir.getString(ExifSubIFDDirectory.TAG_MODEL);
                if (model != null) {
                    photo.setCameraModel(model.trim());
                }
            }
        } catch (Exception e) {
            log.warn("EXIF 提取失败: {}", file.getAbsolutePath());
        }
    }

    private boolean isImage(String name) {
        String lower = name.toLowerCase();
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".png") || lower.endsWith(".gif")
                || lower.endsWith(".webp") || lower.endsWith(".bmp")
                || lower.endsWith(".heic");
    }

    public Page<Photo> pagePhotos(int page, int size, String sort, Integer recentDays) {
        LambdaQueryWrapper<Photo> wrapper = new LambdaQueryWrapper<>();

        if (recentDays != null && recentDays > 0) {
            wrapper.ge(Photo::getImportTime, LocalDateTime.now().minusDays(recentDays));
        }

        if ("importTime".equals(sort)) {
            wrapper.orderByDesc(Photo::getImportTime);
        } else {
            wrapper.orderByDesc(Photo::getTakenAt);
        }

        return photoMapper.selectPage(new Page<>(page, size), wrapper);
    }

    public List<Photo> getRecentImportedPhotos(int days, int limit) {
        LocalDateTime since = LocalDateTime.now().minusDays(days);
        return photoMapper.selectList(
                new LambdaQueryWrapper<Photo>()
                        .ge(Photo::getImportTime, since)
                        .orderByDesc(Photo::getImportTime)
                        .last("LIMIT " + Math.max(1, limit))
        );
    }

    public List<Photo> listAll() {
        return photoMapper.selectList(null);
    }

    /** 清理文件已不存在的记录，连带向量与标签关系 */
    public int cleanMissing() {
        List<Photo> all = photoMapper.selectList(null);
        int removed = 0;
        for (Photo photo : all) {
            if (!new File(photo.getFilePath()).exists()) {
                vectorService.removeVector(photo.getId());
                photoTagMapper.delete(new LambdaQueryWrapper<PhotoTag>()
                        .eq(PhotoTag::getPhotoId, photo.getId()));
                photoMapper.deleteById(photo.getId());
                removed++;
                log.info("已清理失效照片: {}", photo.getFilePath());
            }
        }
        return removed;
    }

    /** 只删绝对路径且不含 ".." 的文件，防止路径来自脏数据时越权删除 */
    private boolean isSafePath(String filePath) {
        if (filePath == null || filePath.isEmpty()) return false;
        File f = new File(filePath);
        if (!f.isAbsolute()) return false;
        String normalized = f.toPath().normalize().toString();
        return !normalized.contains("..");
    }

    public boolean deletePhoto(Long photoId) {
        Photo photo = photoMapper.selectById(photoId);
        if (photo == null) return false;

        vectorService.removeVector(photoId);
        photoTagMapper.delete(new LambdaQueryWrapper<PhotoTag>()
                .eq(PhotoTag::getPhotoId, photoId));

        // 路径不安全时只删 DB 记录
        String filePath = photo.getFilePath();
        if (isSafePath(filePath)) {
            File file = new File(filePath);
            if (file.exists() && !file.delete()) {
                log.warn("文件删除失败，仅清理数据库记录: {}", filePath);
            }
        } else {
            log.warn("检测到不安全路径，仅清理数据库记录: {}", filePath);
        }

        photoMapper.deleteById(photoId);
        log.info("已删除照片: id={}, file={}", photoId, filePath);
        return true;
    }

    /** @return { deletedCount, failed: [photoId, ...] } */
    public Map<String, Object> deletePhotos(List<Long> photoIds) {
        int deleted = 0;
        List<Long> failed = new ArrayList<>();
        for (Long id : photoIds) {
            try {
                if (deletePhoto(id)) {
                    deleted++;
                } else {
                    failed.add(id);
                }
            } catch (Exception e) {
                log.error("批量删除照片失败: id={}", id, e);
                failed.add(id);
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("deletedCount", deleted);
        result.put("failed", failed);
        return result;
    }

    private static final String ILLEGAL_NAME_CHARS = "<>:\"/\\|?*";

    /** 只改文件名不改目录；未写扩展名时沿用原扩展名 */
    public Photo renamePhoto(Long photoId, String newFileName) {
        Photo photo = photoMapper.selectById(photoId);
        if (photo == null) {
            throw new RuntimeException("照片不存在");
        }

        String name = newFileName == null ? "" : newFileName.trim();
        if (name.isEmpty()) {
            throw new RuntimeException("文件名不能为空");
        }
        if (name.length() > 200) {
            throw new RuntimeException("文件名过长");
        }
        for (char c : ILLEGAL_NAME_CHARS.toCharArray()) {
            if (name.indexOf(c) >= 0) {
                throw new RuntimeException("文件名不能包含字符 " + c);
            }
        }
        if (name.contains("..")) {
            throw new RuntimeException("文件名不能包含 ..");
        }

        String oldPathStr = photo.getFilePath();
        if (!isSafePath(oldPathStr)) {
            throw new RuntimeException("文件路径不安全，无法重命名");
        }
        Path oldPath = Paths.get(oldPathStr);
        if (!Files.exists(oldPath)) {
            throw new RuntimeException("原文件不存在，无法重命名");
        }

        // 未写扩展名时沿用原扩展名（"." 后不是 2-5 位字母数字视为无扩展名）
        String oldName = oldPath.getFileName().toString();
        int dot = oldName.lastIndexOf('.');
        int newDot = name.lastIndexOf('.');
        boolean hasExtension = newDot >= 0
                && name.length() - newDot - 1 >= 2
                && name.length() - newDot - 1 <= 5
                && name.substring(newDot + 1).matches("[A-Za-z0-9]+");
        if (dot >= 0 && !hasExtension) {
            name = name + oldName.substring(dot);
        }

        Path target = oldPath.resolveSibling(name);
        if (target.equals(oldPath)) {
            return photo;
        }
        if (Files.exists(target)) {
            throw new RuntimeException("同名文件已存在");
        }

        try {
            Files.move(oldPath, target);
        } catch (Exception e) {
            log.error("重命名文件失败: {} -> {}", oldPathStr, name, e);
            throw new RuntimeException("重命名失败: " + e.getMessage());
        }

        photo.setFileName(name);
        photo.setFilePath(target.toString());
        photoMapper.updateById(photo);
        log.info("已重命名照片: id={}, {} -> {}", photoId, oldName, name);
        return photo;
    }

    /**
     * 取消扫描：移出图库但保留磁盘文件，重新扫描该文件夹会再次入库。
     *
     * @return { unscanCount, failed: [photoId, ...] }
     */
    public Map<String, Object> unscanPhotos(List<Long> photoIds) {
        int unscanCount = 0;
        List<Long> failed = new ArrayList<>();
        for (Long id : photoIds) {
            try {
                Photo photo = photoMapper.selectById(id);
                if (photo == null) {
                    failed.add(id);
                    continue;
                }
                vectorService.removeVector(id);
                photoTagMapper.delete(new LambdaQueryWrapper<PhotoTag>()
                        .eq(PhotoTag::getPhotoId, id));
                photoMapper.deleteById(id);
                unscanCount++;
                log.info("已取消扫描（保留磁盘文件）: id={}, file={}", id, photo.getFilePath());
            } catch (Exception e) {
                log.error("取消扫描失败: id={}", id, e);
                failed.add(id);
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("unscanCount", unscanCount);
        result.put("failed", failed);
        return result;
    }
}