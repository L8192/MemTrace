package com.photo.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/**
 * Agent 对话统一返回结构
 * <p>
 * text   : 给用户的自然语言回复
 * action : null / "search"（前端跳搜索页展示结果）/ "tag"（前端弹确认框后执行打标）
 * params : 动作参数，search → { q }；tag → { label, limit }
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AgentReply {
    private String text;
    private String action;
    private Map<String, Object> params;
}
