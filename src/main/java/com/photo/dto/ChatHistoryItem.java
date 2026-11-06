package com.photo.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 聊天历史条目（role: user / agent） */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ChatHistoryItem {
    private String role;
    private String content;
}
