package com.photo.dto;

import lombok.Data;
import java.util.List;

@Data
public class BatchTagRequest {
    private List<Long> photoIds; // 要打标签的图片 ID 列表
    private String tagName;      // 标签名
}