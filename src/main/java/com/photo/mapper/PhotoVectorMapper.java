package com.photo.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.photo.entity.PhotoVector;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.type.ByteArrayTypeHandler;

import java.util.List;

public interface PhotoVectorMapper extends BaseMapper<PhotoVector> {

    /** 强制查出所有字段，并显式指定 vector 字段用 ByteArrayTypeHandler */
    @Select("SELECT id, photo_id, vector, model FROM photo_vectors")
    @Results({
            @Result(column = "id", property = "id"),
            @Result(column = "photo_id", property = "photoId"),
            @Result(column = "vector", property = "vector", typeHandler = ByteArrayTypeHandler.class),
            @Result(column = "model", property = "model")
    })
    List<PhotoVector> selectAllVectors();
}