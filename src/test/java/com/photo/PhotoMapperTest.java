package com.photo;

import com.photo.entity.Photo;
import com.photo.mapper.PhotoMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.LocalDateTime;

@SpringBootTest
class PhotoMapperTest {

    @Autowired
    private PhotoMapper photoMapper;

    @Test
    void testInsertAndSelect() {
        Photo photo = new Photo();
        photo.setFilePath("/Users/test/photos/1.jpg");
        photo.setFileName("1.jpg");
        photo.setTakenAt(LocalDateTime.now());
        photo.setFileSize(2048000L);
        photo.setStatus("done");
        photo.setImportTime(LocalDateTime.now());

        int rows = photoMapper.insert(photo);
        System.out.println("插入行数：" + rows);
        System.out.println("自增 ID：" + photo.getId());

        // 2. 按 ID 查询
        Photo saved = photoMapper.selectById(photo.getId());
        System.out.println("查询结果：" + saved);

        saved.setStatus("pending");
        photoMapper.updateById(saved);
    }
}