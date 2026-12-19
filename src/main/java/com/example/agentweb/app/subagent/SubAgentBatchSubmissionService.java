package com.example.agentweb.app.subagent;

import com.example.agentweb.domain.auth.CurrentUserProvider;
import com.example.agentweb.domain.subagent.SubAgentDefinition;
import com.example.agentweb.domain.subagent.SubAgentDraftConfig;
import com.example.agentweb.domain.subagent.SubAgentInvocation;
import com.example.agentweb.domain.subagent.SubAgentInvocationRepository;
import com.example.agentweb.domain.subagent.SubAgentInvocationTarget;
import com.example.agentweb.domain.subagent.SubAgentRepository;
import com.example.agentweb.domain.subagent.SubAgentRevision;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 将结构化子 agent 选择冻结为父 Run 下的调用批次。
 *
 * @author alex
 * @since 2026-11-07
 */
@Service
public class SubAgentBatchSubmissionService {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final SubAgentRepository definitionRepository;
    private final SubAgentInvocationRepository invocationRepository;
    private final SubAgentCapabilityPublisher capabilityPublisher;
    private final SubAgentSnapshotCodec snapshotCodec;
    private final CurrentUserProvider currentUserProvider;
    private final Clock clock;

    public SubAgentBatchSubmissionService(
            SubAgentRepository definitionRepository,
            SubAgentInvocationRepository invocationRepository,
            SubAgentCapabilityPublisher capabilityPublisher,
            SubAgentSnapshotCodec snapshotCodec,
            CurrentUserProvider currentUserProvider,
            Clock clock) {
        this.definitionRepository = definitionRepository;
        this.invocationRepository = invocationRepository;
        this.capabilityPublisher = capabilityPublisher;
        this.snapshotCodec = snapshotCodec;
        this.currentUserProvider = currentUserProvider;
        this.clock = clock;
    }

    @Transactional
    public boolean submitChat(String runId, List<SubAgentInvocationTarget> targets,
                              String profileId, String model, String reasoningEffort,
                              Set<SubAgentInvocationTarget> allowedTargets,
                              boolean enforceAllowedTargets) {
        if (targets == null || targets.isEmpty()) {
            return false;
        }
        if (profileId != null || model != null || reasoningEffort != null) {
            throw new IllegalArgumentException(
                    "sub-agent selection cannot be combined with profile or model overrides");
        }
        String userId = currentUserProvider.currentUserId();
        if (userId == null || userId.isBlank()) {
            throw new IllegalStateException("authenticated user is required for sub-agent selection");
        }
        return createBatch(runId, targets, userId, allowedTargets, enforceAllowedTargets,
                Map.of("surface", "CHAT", "userId", userId));
    }

    private boolean createBatch(String runId, List<SubAgentInvocationTarget> targets,
                                String userId, Set<SubAgentInvocationTarget> allowedTargets,
                                boolean enforceAllowedTargets, Map<String, String> context) {
        Set<String> selectedAgentIds = new HashSet<String>();
        List<SubAgentInvocation> invocations = new ArrayList<SubAgentInvocation>();
        int ordinal = 0;
        for (SubAgentInvocationTarget target : targets) {
            if (!selectedAgentIds.add(target.getAgentId())) {
                throw new IllegalArgumentException("sub-agent targets must be unique");
            }
            if (enforceAllowedTargets && !allowedTargets.contains(target)) {
                throw new IllegalArgumentException("sub-agent is not allowed by the stage");
            }
            SubAgentDefinition definition = definitionRepository.findById(target.getAgentId())
                    .orElseThrow(() -> new IllegalArgumentException(
                            "sub-agent is unavailable: " + target.getAgentId()));
            definition.requireAvailableTo(userId);
            SubAgentRevision revision = definition.requireRevision(target.getRevision());
            SubAgentDraftConfig config = revision.getConfiguration();
            capabilityPublisher.validateAndArchive(config);
            String snapshotJson = snapshotCodec.writeSnapshot(
                    definition.getId(), revision.getRevision(),
                    config.getMentionName(), config.getDisplayName(), config);
            invocations.add(new SubAgentInvocation(
                    UUID.randomUUID().toString(), runId, definition.getId(),
                    revision.getRevision(), ordinal++, snapshotJson, clock.instant()));
        }
        String requestHash = requestHash(runId, targets);
        invocationRepository.createBatch(runId, requestHash,
                writeContext(context), invocations);
        return true;
    }

    private String requestHash(String runId, List<SubAgentInvocationTarget> targets) {
        StringBuilder value = new StringBuilder(runId);
        for (SubAgentInvocationTarget target : targets) {
            value.append('|').append(target.getAgentId())
                    .append('@').append(target.getRevision());
        }
        return com.example.agentweb.domain.shared.CanonicalHashing.sha256(value.toString());
    }

    private String writeContext(Map<String, String> context) {
        try {
            return MAPPER.writeValueAsString(new LinkedHashMap<String, String>(context));
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("sub-agent batch context could not be serialized", failure);
        }
    }
}
