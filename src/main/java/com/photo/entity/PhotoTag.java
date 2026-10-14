package com.photo.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

@Data
@TableName("photo_tags")
public class PhotoTag {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long photoId;

    private Long tagId;
}