package com.example.agentweb.app.chatrun;

import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.chatrun.ChatRunNotFoundException;
import com.example.agentweb.domain.chatrun.ChatRunRepository;
import java.util.Objects;

/**
 * 校验持久化运行来源后启动普通聊天。
 *
 * @author alex
 * @since 2026-08-01
 */
public final class RunOriginRoutingChatRunLauncher
        implements ChatRunLauncher {

    private final ChatRunRepository runRepository;
    private final ChatRunLauncher chatLauncher;

    public RunOriginRoutingChatRunLauncher(
            ChatRunRepository runRepository,
            ChatRunLauncher chatLauncher) {
        this.runRepository = Objects.requireNonNull(
                runRepository, "runRepository");
        this.chatLauncher = Objects.requireNonNull(chatLauncher, "chatLauncher");
    }

    @Override
    public void launch(ChatRunId runId) {
        ChatRunId requiredRunId = Objects.requireNonNull(runId, "runId");
        ChatRun run = runRepository.findById(requiredRunId)
                .orElseThrow(() -> new ChatRunNotFoundException(
                        requiredRunId.getValue()));
        run.requireOrdinaryChat();
        chatLauncher.launch(requiredRunId);
    }
}
