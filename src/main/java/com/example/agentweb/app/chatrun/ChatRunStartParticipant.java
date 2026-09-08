package com.example.agentweb.app.chatrun;

import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.chatrun.RunOrigin;

/**
 * ChatRun 首次进入 RUNNING 时，按来源执行同事务外 afterCommit 后果的中性扩展点。
 *
 * @author alex
 * @since 2026-09-08
 */
public interface ChatRunStartParticipant {

    RunOrigin origin();

    void onStarted(ChatRunId runId);
}
