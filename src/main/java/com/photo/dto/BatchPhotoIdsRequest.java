package com.photo.dto;

import lombok.Data;
import java.util.List;

@Data
public class BatchPhotoIdsRequest {
    private List<Long> photoIds;
}
