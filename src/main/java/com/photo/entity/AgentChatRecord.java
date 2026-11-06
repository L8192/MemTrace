package com.photo.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * Agent 聊天记录：持久化到 SQLite，重启后仍能恢复。
 * 仅保留最近 50 条，供前端展示；Agent 记忆窗口另取最近 20 条。
 */
@Data
@TableName("agent_chat_history")
public class AgentChatRecord {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** user / agent */
    private String role;

    private String content;

    private LocalDateTime createdAt;
}
