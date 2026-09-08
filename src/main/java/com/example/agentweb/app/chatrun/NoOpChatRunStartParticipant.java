package com.example.agentweb.app.chatrun;

import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.chatrun.RunOrigin;
import org.springframework.stereotype.Component;

/**
 * 普通 Chat 启动没有额外聚合参与者。
 *
 * @author alex
 * @since 2026-09-08
 */
@Component
public final class NoOpChatRunStartParticipant
        implements ChatRunStartParticipant {

    @Override
    public RunOrigin origin() {
        return RunOrigin.CHAT;
    }

    @Override
    public void onStarted(ChatRunId runId) {
        // Ordinary Chat has no additional aggregate to update.
    }
}
