package com.photo.service;

/**
 * Agent 模型 API Key 提供者（扩展点）
 * <p>
 * 当前实现从 application.yml 读取；后续做"用户在设置页自定义 Key"时，
 * 新增一个实现类（如从数据库/内存设置读取）并标注 @Primary 即可，
 * AgentChatService 会在 Key 变化时自动重建模型，Agent 代码无需改动。
 */
public interface AgentKeyProvider {

    /** @return 当前生效的 API Key，可能为空（未配置） */
    String getApiKey();
}
