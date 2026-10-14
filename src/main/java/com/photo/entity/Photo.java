package com.photo.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("photos")
public class Photo {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String filePath;

    private String fileName;

    private Long fileSize;

    private LocalDateTime takenAt;

    private String cameraModel;

    /** OCR 识别出的文字，第一版先留空 */
    private String ocrText;

    /** pending / done / failed */
    private String status;

    /** 导入时间：首次被扫描入库的时间，用于查看新导入的图片 */
    private LocalDateTime importTime;
}