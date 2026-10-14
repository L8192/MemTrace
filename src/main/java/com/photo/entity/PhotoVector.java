package com.photo.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import org.apache.ibatis.type.ByteArrayTypeHandler;

@Data
@TableName("photo_vectors")
public class PhotoVector {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long photoId;

    /** 显式指定 TypeHandler，确保 BLOB 能被正确映射为 byte[] */
    @TableField(typeHandler = ByteArrayTypeHandler.class)
    private byte[] vector;

    private String model;
}