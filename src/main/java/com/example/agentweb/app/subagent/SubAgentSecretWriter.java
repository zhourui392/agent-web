package com.example.agentweb.app.subagent;

/**
 * 保存子 agent API Key 并返回仅服务端使用的版本引用。
 *
 * @author alex
 * @since 2026-11-07
 */
public interface SubAgentSecretWriter {

    String write(String apiKey);
}
