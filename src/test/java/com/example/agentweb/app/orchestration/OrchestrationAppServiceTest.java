package com.example.agentweb.app.orchestration;

import com.example.agentweb.app.chatrun.ChatRunLifecycleService;
import com.example.agentweb.app.orchestration.OrchestrationViewModels.McpToolResult;
import com.example.agentweb.app.orchestration.OrchestrationViewModels.SpawnDelegationCommand;
import com.example.agentweb.app.orchestration.port.DelegationDiffDetail;
import com.example.agentweb.app.orchestration.port.DelegationWorktreePort;
import com.example.agentweb.app.orchestration.port.IntegrationOutcome;
import com.example.agentweb.app.orchestration.port.IssueLeaseRequest;
import com.example.agentweb.app.orchestration.port.IssuedOrchestrationLease;
import com.example.agentweb.app.orchestration.port.RepoIntegrationResult;
import com.example.agentweb.app.runtime.port.AgentExecutionGateway;
import com.example.agentweb.app.runtime.port.AgentExecutionPlan;
import com.example.agentweb.app.runtime.port.RuntimeEvent;
import com.example.agentweb.app.runtime.port.RuntimeEventSink;
import com.example.agentweb.app.runtime.port.RuntimeEventType;
import com.example.agentweb.app.runtime.port.RuntimeHandle;
import com.example.agentweb.app.runtime.port.RuntimeObservation;
import com.example.agentweb.app.runtime.port.RuntimeSemanticEvent;
import com.example.agentweb.app.runtime.port.RuntimeTermination;
import com.example.agentweb.app.runtime.port.RuntimeTerminationReason;
import com.example.agentweb.app.subagent.SubAgentCapabilityBindingResolver;
import com.example.agentweb.app.subagent.SubAgentSnapshotCodec;
import com.example.agentweb.domain.auth.CurrentUserProvider;
import com.example.agentweb.domain.chat.SessionRepository;
import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.chatrun.ChatRunRecoveryDecision;
import com.example.agentweb.domain.chatrun.ChatRunRepository;
import com.example.agentweb.domain.chatrun.ChatRunStatus;
import com.example.agentweb.domain.mode.OrchestrationPolicy;
import com.example.agentweb.domain.orchestration.AgentDelegation;
import com.example.agentweb.domain.orchestration.AgentDelegationRepository;
import com.example.agentweb.domain.orchestration.DelegationCleanupStatus;
import com.example.agentweb.domain.orchestration.DelegationIntegrationStatus;
import com.example.agentweb.domain.orchestration.DelegationMergeLogEntry;
import com.example.agentweb.domain.orchestration.DelegationMergeOutcome;
import com.example.agentweb.domain.orchestration.DelegationMergeStrategy;
import com.example.agentweb.domain.orchestration.DelegationRepoWorktree;
import com.example.agentweb.domain.orchestration.DelegationStatus;
import com.example.agentweb.domain.orchestration.DelegationWorktree;
import com.example.agentweb.domain.orchestration.DelegationWorktreeNamespace;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.subagent.SubAgentDefinition;
import com.example.agentweb.domain.subagent.SubAgentDraftConfig;
import com.example.agentweb.domain.subagent.SubAgentRepository;
import com.example.agentweb.domain.subagent.SubAgentWorkspaceAccess;
import com.example.agentweb.infra.orchestration.InMemoryOrchestrationLeaseStore;
import com.example.agentweb.infra.subagent.SubAgentJsonCodec;
import com.example.agentweb.support.OrchestrationTestFixtures;
import com.example.agentweb.support.RealTempDir;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Application orchestration tests covering T10, T11, T13, T14, and T15.
 *
 * @author zhourui
 * @since 2026-12-19
 */
class OrchestrationAppServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-19T12:00:00Z");
    private static final int WAIT_SECONDS = 5;
    private static final int MAX_GLOBAL_PROCS = 8;

    @RealTempDir
    Path tempDir;

    private Clock clock;
    private Path repoDir;
    private AgentExecutionPlan parentPlan;
    private InMemoryDelegationRepo delegationRepo;
    private SubAgentRepository subAgentRepo;
    private SubAgentSnapshotCodec snapshotCodec;
    private ChatRunLifecycleService lifecycleService;
    private InMemoryOrchestrationLeaseStore leaseStore;
    private DelegationWorktreePort worktreePort;
    private AgentExecutionGateway executionGateway;
    private DelegationRuntimeCoordinator runtimeCoordinator;
    private DelegationStateStore stateStore;
    private OrchestrationAppService appService;
    private OrchestrationRecoveryObserver recoveryObserver;
    private Map<String, RuntimeEventSink> sinks;
    private Map<String, RuntimeHandle> handles;
    private AtomicInteger handleSeq;
    private ChatRun parentRun;

    @BeforeEach
    void setUp() throws Exception {
        clock = Clock.fixed(NOW, ZoneOffset.UTC);
        repoDir = Files.createDirectory(tempDir.resolve("repo"));
        parentPlan = OrchestrationTestFixtures.readOnlyPlan("run-1", repoDir);
        delegationRepo = new InMemoryDelegationRepo();
        subAgentRepo = mock(SubAgentRepository.class);
        snapshotCodec = new SubAgentJsonCodec(new ObjectMapper());
        lifecycleService = mock(ChatRunLifecycleService.class);
        leaseStore = new InMemoryOrchestrationLeaseStore(clock);
        worktreePort = mock(DelegationWorktreePort.class);
        executionGateway = mock(AgentExecutionGateway.class);
        sinks = new ConcurrentHashMap<>();
        handles = new ConcurrentHashMap<>();
        handleSeq = new AtomicInteger();

        DelegationWorktreeJsonCodec worktreeCodec = new DelegationWorktreeJsonCodec();
        stateStore = new DelegationStateStore(delegationRepo, lifecycleService, snapshotCodec, worktreeCodec, clock);
        DelegationEventBuffer eventBuffer = new DelegationEventBuffer(stateStore);
        runtimeCoordinator = new DelegationRuntimeCoordinator(
                executionGateway, stateStore, eventBuffer, worktreePort, worktreeCodec);

        SubAgentCapabilityBindingResolver capResolver = mock(SubAgentCapabilityBindingResolver.class);
        when(capResolver.resolve(any(), any(Integer.class), any(), any(), any(), any(), any()))
                .thenReturn(parentPlan.getCapabilityBinding());
        DelegationExecutionPlanFactory planFactory = new DelegationExecutionPlanFactory(snapshotCodec, capResolver);

        ChatRunRepository runRepo = mock(ChatRunRepository.class);
        parentRun = ChatRun.submit(ChatRunId.of("run-1"), "sess-1", 1L, "idem-1", false, NOW);
        parentRun.start(NOW);
        when(runRepo.findById(ChatRunId.of("run-1"))).thenReturn(Optional.of(parentRun));

        OrchestrationSpawnService spawnService = new OrchestrationSpawnService(
                new OrchestrationSpawnService.CatalogDeps(
                        delegationRepo, subAgentRepo, snapshotCodec, new OrchestrationCapacityGuard(MAX_GLOBAL_PROCS)),
                new OrchestrationSpawnService.ExecutionDeps(
                        worktreePort, worktreeCodec, planFactory, stateStore, runtimeCoordinator),
                clock);
        OrchestrationWorktreeService worktreeService = new OrchestrationWorktreeService(
                worktreePort, worktreeCodec, stateStore);
        OrchestrationAppService.SupportDeps supportDeps = new OrchestrationAppService.SupportDeps(
                runRepo, mock(SessionRepository.class), mock(CurrentUserProvider.class), leaseStore, snapshotCodec);
        appService = new OrchestrationAppService(
                spawnService, worktreeService, stateStore, runtimeCoordinator, supportDeps);
        recoveryObserver = new OrchestrationRecoveryObserver(
                leaseStore, stateStore, delegationRepo, runRepo, runtimeCoordinator);

        stubRolesAndPorts();
    }

    @Test
    void t10FullMasterOrchestrationFlowKeepsParentRunActive() {
        OrchestrationLease lease = issueLease(OrchestrationPolicy.builder().enabled(true).build()).lease();

        McpToolResult roles = appService.listRoleAgents(lease);
        assertFalse(roles.error());

        McpToolResult ro = appService.spawnRoleAgent(lease, SpawnDelegationCommand.builder()
                .mentionName("reviewer").taskPrompt("Review auth").build());
        McpToolResult w1 = appService.spawnRoleAgent(lease, SpawnDelegationCommand.builder()
                .mentionName("coder").taskPrompt("Edit A").build());
        McpToolResult w2 = appService.spawnRoleAgent(lease, SpawnDelegationCommand.builder()
                .mentionName("coder").taskPrompt("Edit B").build());
        assertFalse(ro.error());
        assertFalse(w1.error());
        assertFalse(w2.error());

        String idRo = (String) ro.payload().get("delegationId");
        String idW1 = (String) w1.payload().get("delegationId");
        String idW2 = (String) w2.payload().get("delegationId");
        emitComplete(idRo, "thread-ro", "Looks good");
        emitComplete(idW1, "thread-w1", "Done A");
        emitComplete(idW2, "thread-w2", "Done B");

        McpToolResult waited = appService.waitDelegations(lease, List.of(idRo, idW1, idW2), "ALL", WAIT_SECONDS);
        assertTrue((Boolean) waited.payload().get("completed"));
        assertEquals(ChatRunStatus.RUNNING, parentRun.getStatus());

        McpToolResult detail = appService.getDelegationDetail(lease, idW1, ".", "a.txt");
        assertFalse(detail.error());
        assertNotNull(detail.payload().get("diff"));

        McpToolResult integrated = appService.integrateDelegation(lease, idW1, "MERGE_NO_FF");
        assertFalse(integrated.error());
        assertEquals("INTEGRATED", integrated.payload().get("integrationStatus"));
        assertEquals(1, delegationRepo.findMergeLogs(idW1).size());
        verify(lifecycleService, never()).complete(any(), any(), any(Integer.class), any());
    }

    @Test
    void t11AllowsRepeatedRoleAndResumesWithOriginalWorktreeAndResumeId() {
        OrchestrationLease lease = issueLease(OrchestrationPolicy.builder().enabled(true).build()).lease();
        McpToolResult first = appService.spawnRoleAgent(lease, SpawnDelegationCommand.builder()
                .mentionName("coder").taskPrompt("Pass 1").build());
        String firstId = (String) first.payload().get("delegationId");
        emitComplete(firstId, "thread-resume-1", "First pass done");
        appService.waitDelegations(lease, List.of(firstId), "ALL", WAIT_SECONDS);

        McpToolResult second = appService.spawnRoleAgent(lease, SpawnDelegationCommand.builder()
                .mentionName("coder").taskPrompt("Pass 2").resumeDelegationId(firstId).build());
        assertFalse(second.error());
        String secondId = (String) second.payload().get("delegationId");
        AgentDelegation resumed = delegationRepo.findById(secondId).orElseThrow();
        assertEquals(firstId, resumed.getResumedFromId());
        assertEquals(delegationRepo.findById(firstId).orElseThrow().getWorktreeJson(), resumed.getWorktreeJson());
    }

    @Test
    void t13RejectsRevokedRoleBudgetExceededAndManualReviewIntegrate() {
        OrchestrationPolicy tight = OrchestrationPolicy.builder()
                .enabled(true)
                .maxConcurrentDelegations(1)
                .maxTotalDelegations(1)
                .integrationMode(OrchestrationPolicy.IntegrationMode.MANUAL_REVIEW)
                .build();
        OrchestrationLease lease = issueLease(tight).lease();

        McpToolResult denied = appService.spawnRoleAgent(lease, SpawnDelegationCommand.builder()
                .mentionName("revoked").taskPrompt("Should fail").build());
        assertTrue(denied.error());
        assertEquals("ROLE_UNAUTHORIZED", denied.payload().get("errorCode"));

        McpToolResult ok = appService.spawnRoleAgent(lease, SpawnDelegationCommand.builder()
                .mentionName("reviewer").taskPrompt("Run 1").build());
        String id = (String) ok.payload().get("delegationId");
        McpToolResult overBudget = appService.spawnRoleAgent(lease, SpawnDelegationCommand.builder()
                .mentionName("reviewer").taskPrompt("Run 2").build());
        assertTrue(overBudget.error());
        assertEquals("TOTAL_BUDGET_EXCEEDED", overBudget.payload().get("errorCode"));

        McpToolResult manual = appService.integrateDelegation(lease, id, "MERGE_NO_FF");
        assertTrue(manual.error());
        assertEquals("MANUAL_REVIEW_REQUIRED", manual.payload().get("errorCode"));
    }

    @Test
    void t14SingleStopAndParentStopRevokeLeaseAndCascadeCancel() {
        IssuedOrchestrationLease issued = issueLease(OrchestrationPolicy.builder().enabled(true).build());
        McpToolResult first = appService.spawnRoleAgent(issued.lease(), SpawnDelegationCommand.builder()
                .mentionName("reviewer").taskPrompt("One").build());
        McpToolResult second = appService.spawnRoleAgent(issued.lease(), SpawnDelegationCommand.builder()
                .mentionName("coder").taskPrompt("Two").build());
        String firstId = (String) first.payload().get("delegationId");
        String secondId = (String) second.payload().get("delegationId");

        McpToolResult singleStop = appService.stopDelegation(issued.lease(), firstId);
        assertFalse(singleStop.error());
        assertEquals("CANCEL_REQUESTED", singleStop.payload().get("status"));
        assertTrue(leaseStore.verify(issued.rawToken()).isPresent());
        verify(executionGateway).requestStop(handles.get(firstId));
        assertEquals(ChatRunStatus.RUNNING, parentRun.getStatus());

        appService.onParentStopRequested("run-1");
        assertTrue(leaseStore.verify(issued.rawToken()).isEmpty());
        verify(executionGateway).requestStop(handles.get(secondId));
    }

    @Test
    void t15RecoveryInterruptsActiveDelegationsAndPreservesActiveWorktree() {
        OrchestrationLease lease = issueLease(OrchestrationPolicy.builder().enabled(true).build()).lease();
        McpToolResult spawned = appService.spawnRoleAgent(lease, SpawnDelegationCommand.builder()
                .mentionName("coder").taskPrompt("Edit").build());
        String id = (String) spawned.payload().get("delegationId");
        assertEquals(DelegationStatus.RUNNING, delegationRepo.findById(id).orElseThrow().getStatus());

        recoveryObserver.reconciled(parentRun, ChatRunRecoveryDecision.INTERRUPT);

        AgentDelegation after = delegationRepo.findById(id).orElseThrow();
        assertEquals(DelegationStatus.INTERRUPTED, after.getStatus());
        assertEquals(DelegationCleanupStatus.ACTIVE, after.getCleanupStatus());
        assertNotNull(after.getWorktreeJson());
        assertNull(leaseStore.verify("any").orElse(null));
    }

    @Test
    void spawnsLocalCodexRoleWithoutEndpointCredentialModelOrReasoning() {
        SubAgentDraftConfig localConfig = SubAgentDraftConfig.builder()
                .mentionName("local-helper")
                .displayName("Local helper")
                .description("Uses host codex defaults")
                .workspaceAccess(SubAgentWorkspaceAccess.READ_ONLY)
                .build();
        SubAgentDefinition localRole = SubAgentDefinition.create("agent-local", localConfig, NOW);
        localRole.publish(0L, localConfig, "admin", NOW);
        localRole.replaceGrants(1L, Set.of("alice"), NOW);
        when(subAgentRepo.findByMentionName("local-helper")).thenReturn(Optional.of(localRole));
        List<AgentExecutionPlan> captured = new ArrayList<>();
        when(executionGateway.start(any(AgentExecutionPlan.class), any(RuntimeEventSink.class)))
                .thenAnswer(inv -> {
                    AgentExecutionPlan plan = inv.getArgument(0);
                    captured.add(plan);
                    String delId = plan.getExecutionIdentity().getExecutionId();
                    RuntimeHandle handle = new RuntimeHandle(delId, "h-" + handleSeq.incrementAndGet());
                    handles.put(delId, handle);
                    sinks.put(delId, inv.getArgument(1));
                    return handle;
                });

        OrchestrationLease lease = issueLease(OrchestrationPolicy.builder().enabled(true).build()).lease();
        McpToolResult result = appService.spawnRoleAgent(lease, SpawnDelegationCommand.builder()
                .mentionName("local-helper").taskPrompt("Inspect repo").build());

        assertFalse(result.error());
        assertEquals(1, captured.size());
        AgentExecutionPlan childPlan = captured.get(0);
        assertNull(childPlan.getRuntimeSelection().getEndpoint());
        assertNull(childPlan.getRuntimeSelection().getModel());
        assertNull(childPlan.getRuntimeSelection().getReasoningEffort());
        assertNull(childPlan.getSubAgentBinding().getCredentialReference());
    }

    @Test
    void spawnsAntigravityRoleAgentWithAntigravitySelection() {
        SubAgentDraftConfig config = SubAgentDraftConfig.builder()
                .agentType(AgentType.ANTIGRAVITY).mentionName("agy-helper").displayName("AGY")
                .workspaceAccess(SubAgentWorkspaceAccess.READ_ONLY).build();
        SubAgentDefinition role = SubAgentDefinition.create("agent-agy", config, NOW);
        role.publish(0L, config, "admin", NOW);
        role.replaceGrants(1L, Set.of("alice"), NOW);
        when(subAgentRepo.findByMentionName("agy-helper")).thenReturn(Optional.of(role));
        List<AgentExecutionPlan> captured = new ArrayList<>();
        when(executionGateway.start(any(AgentExecutionPlan.class), any(RuntimeEventSink.class)))
                .thenAnswer(inv -> {
                    AgentExecutionPlan plan = inv.getArgument(0);
                    captured.add(plan);
                    String id = plan.getExecutionIdentity().getExecutionId();
                    RuntimeHandle handle = new RuntimeHandle(id, "h-" + handleSeq.incrementAndGet());
                    handles.put(id, handle);
                    sinks.put(id, inv.getArgument(1));
                    return handle;
                });
        OrchestrationLease lease = issueLease(OrchestrationPolicy.builder().enabled(true).build()).lease();
        McpToolResult result = appService.spawnRoleAgent(lease, SpawnDelegationCommand.builder()
                .mentionName("agy-helper").taskPrompt("Check code").build());
        assertFalse(result.error());
        assertEquals(AgentType.ANTIGRAVITY, captured.get(0).getRuntimeSelection().getAgentType());
        assertNull(captured.get(0).getRuntimeSelection().getEndpoint());
        assertNull(captured.get(0).getSubAgentBinding().getCredentialReference());
    }

    private void stubRolesAndPorts() {
        SubAgentDefinition reviewer = buildRole("agent-ro", "reviewer", SubAgentWorkspaceAccess.READ_ONLY, true);
        SubAgentDefinition coder = buildRole("agent-rw", "coder", SubAgentWorkspaceAccess.ISOLATED_WRITE, true);
        SubAgentDefinition revoked = buildRole("agent-rev", "revoked", SubAgentWorkspaceAccess.READ_ONLY, false);
        when(subAgentRepo.findAll()).thenReturn(List.of(reviewer, coder, revoked));
        when(subAgentRepo.findByMentionName("reviewer")).thenReturn(Optional.of(reviewer));
        when(subAgentRepo.findByMentionName("coder")).thenReturn(Optional.of(coder));
        when(subAgentRepo.findByMentionName("revoked")).thenReturn(Optional.of(revoked));

        when(worktreePort.allocate(any())).thenAnswer(inv -> sampleWorktree());
        when(worktreePort.snapshot(any())).thenAnswer(inv -> sampleWorktree());
        when(worktreePort.diffDetail(any())).thenReturn(new DelegationDiffDetail(".", "+ok", false, List.of("a.txt")));
        when(worktreePort.integrate(any())).thenReturn(new IntegrationOutcome(
                DelegationIntegrationStatus.INTEGRATED,
                List.of(RepoIntegrationResult.builder()
                        .repoRelPath(".")
                        .strategy(DelegationMergeStrategy.MERGE_NO_FF)
                        .beforeCommit("1111")
                        .afterCommit("2222")
                        .outcome(DelegationMergeOutcome.INTEGRATED)
                        .build()),
                List.of(), "ok"));
        when(executionGateway.start(any(AgentExecutionPlan.class), any(RuntimeEventSink.class)))
                .thenAnswer(inv -> {
                    AgentExecutionPlan plan = inv.getArgument(0);
                    RuntimeEventSink sink = inv.getArgument(1);
                    String delId = plan.getExecutionIdentity().getExecutionId();
                    RuntimeHandle handle = new RuntimeHandle(delId, "h-" + handleSeq.incrementAndGet());
                    handles.put(delId, handle);
                    sinks.put(delId, sink);
                    return handle;
                });
    }

    private void emitComplete(String delId, String sessionId, String text) {
        RuntimeHandle handle = handles.get(delId);
        RuntimeEventSink sink = sinks.get(delId);
        when(executionGateway.observe(handle)).thenReturn(RuntimeObservation.terminated(
                handle, 0, RuntimeTerminationReason.COMPLETED,
                new RuntimeTermination(0, RuntimeTerminationReason.COMPLETED).getExitCode()));
        sink.onEvent(new RuntimeEvent(delId, 1L, RuntimeEventType.OUTPUT, "thread.started",
                null, java.util.Collections.singletonList(RuntimeSemanticEvent.providerSession(sessionId))));
        sink.onEvent(new RuntimeEvent(delId, 2L, RuntimeEventType.OUTPUT, "item.completed", text));
        sink.onEvent(new RuntimeEvent(delId, 3L, RuntimeEventType.TERMINATED, "done"));
    }

    private IssuedOrchestrationLease issueLease(OrchestrationPolicy policy) {
        return leaseStore.issue(IssueLeaseRequest.builder()
                .parentRunId("run-1")
                .userId("alice")
                .sessionId("sess-1")
                .workingDir(repoDir.toString())
                .policy(policy)
                .parentPlan(parentPlan)
                .build());
    }

    private SubAgentDefinition buildRole(String id, String mention, SubAgentWorkspaceAccess access, boolean granted) {
        SubAgentDraftConfig config = SubAgentDraftConfig.builder()
                .mentionName(mention)
                .displayName(mention)
                .description(mention + " role")
                .endpoint("https://api.example.com/v1")
                .model("gpt-5")
                .reasoningEffort("medium")
                .credentialReference("sub-agent-secret:TEST")
                .workspaceAccess(access)
                .build();
        SubAgentDefinition def = SubAgentDefinition.create(id, config, NOW);
        def.publish(0L, config, "admin", NOW);
        if (granted) {
            def.replaceGrants(1L, Set.of("alice"), NOW);
        }
        return def;
    }

    private DelegationWorktree sampleWorktree() {
        String ref = DelegationWorktreeNamespace.buildPrivateRef("alice", "run-1", "del-x");
        return DelegationWorktree.builder()
                .worktreeRoot(tempDir.resolve("wt").toString())
                .repos(List.of(DelegationRepoWorktree.builder()
                        .repoRelPath(".")
                        .baseCommit("1111")
                        .worktreePath(tempDir.resolve("wt").toString())
                        .privateRef(ref)
                        .build()))
                .integrationStatus(DelegationIntegrationStatus.UNMERGED)
                .cleanupStatus(DelegationCleanupStatus.ACTIVE)
                .build();
    }

    /**
     * Thread-safe in-memory delegation repository for orchestration flow tests.
     *
     * @since 2026-12-19
     */
    private static final class InMemoryDelegationRepo implements AgentDelegationRepository {

        private final Map<String, AgentDelegation> store = new LinkedHashMap<>();
        private final List<DelegationMergeLogEntry> logs = new ArrayList<>();

        @Override
        public synchronized void save(AgentDelegation delegation) {
            store.put(delegation.getId(), delegation);
        }

        @Override
        public synchronized Optional<AgentDelegation> findById(String id) {
            return Optional.ofNullable(store.get(id));
        }

        @Override
        public synchronized List<AgentDelegation> findByParentRunId(String parentRunId) {
            return store.values().stream()
                    .filter(d -> d.getParentRunId().equals(parentRunId))
                    .toList();
        }

        @Override
        public synchronized Optional<AgentDelegation> findByClientRequestId(String parentRunId, String reqId) {
            return store.values().stream()
                    .filter(d -> d.getParentRunId().equals(parentRunId) && reqId.equals(d.getClientRequestId()))
                    .findFirst();
        }

        @Override
        public synchronized List<AgentDelegation> findAllNonTerminal() {
            return store.values().stream().filter(d -> d.getStatus().isActive()).toList();
        }

        @Override
        public synchronized void update(AgentDelegation delegation) {
            store.put(delegation.getId(), delegation);
        }

        @Override
        public synchronized void recordMergeLog(DelegationMergeLogEntry entry) {
            logs.add(entry);
        }

        @Override
        public synchronized List<DelegationMergeLogEntry> findMergeLogs(String delegationId) {
            return logs.stream().filter(l -> l.getDelegationId().equals(delegationId)).toList();
        }
    }
}
