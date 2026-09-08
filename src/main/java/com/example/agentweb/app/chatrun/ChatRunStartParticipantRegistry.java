package com.example.agentweb.app.chatrun;

import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.chatrun.RunOrigin;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 构造期验证全部 RunOrigin 恰好一个启动参与者，并执行中性来源分派。
 *
 * @author alex
 * @since 2026-09-08
 */
@Component
public final class ChatRunStartParticipantRegistry {

    private final Map<RunOrigin, ChatRunStartParticipant> participants;

    public ChatRunStartParticipantRegistry(
            List<ChatRunStartParticipant> participants) {
        if (participants == null || participants.contains(null)) {
            throw new IllegalArgumentException(
                    "chat run start participants must not contain null");
        }
        EnumMap<RunOrigin, ChatRunStartParticipant> indexed =
                new EnumMap<RunOrigin, ChatRunStartParticipant>(RunOrigin.class);
        for (ChatRunStartParticipant participant : participants) {
            RunOrigin origin = participant.origin();
            if (origin == null) {
                throw new IllegalArgumentException(
                        "chat run start participant origin must not be null");
            }
            if (indexed.put(origin, participant) != null) {
                throw new IllegalStateException(
                        "duplicate chat run start participant origin: " + origin);
            }
        }
        for (RunOrigin origin : RunOrigin.values()) {
            if (!indexed.containsKey(origin)) {
                throw new IllegalStateException(
                        "missing chat run start participant origin: " + origin);
            }
        }
        this.participants = Collections.unmodifiableMap(indexed);
    }

    public void onStarted(ChatRun run) {
        if (run == null) {
            throw new IllegalArgumentException("chat run must not be null");
        }
        ChatRunStartParticipant participant = participants.get(run.getRunOrigin());
        if (participant == null) {
            throw new IllegalStateException(
                    "chat run start participant registry is incomplete");
        }
        participant.onStarted(run.getId());
    }

    public void onStarted(ChatRunId runId, RunOrigin origin) {
        if (runId == null || origin == null) {
            throw new IllegalArgumentException(
                    "chat run id and origin must not be null");
        }
        ChatRunStartParticipant participant = participants.get(origin);
        if (participant == null) {
            throw new IllegalStateException(
                    "chat run start participant registry is incomplete");
        }
        participant.onStarted(runId);
    }
}
