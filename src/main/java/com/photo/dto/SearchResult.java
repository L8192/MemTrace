package com.photo.dto;

import com.photo.entity.Photo;
import lombok.Data;

import java.util.List;

@Data
public class SearchResult {
    private List<Photo> photos;
    private double topSimilarity;
    private boolean suggestAgent;
}