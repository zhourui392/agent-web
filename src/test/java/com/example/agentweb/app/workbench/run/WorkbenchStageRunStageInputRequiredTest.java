package com.example.agentweb.app.workbench.run;

import com.example.agentweb.domain.workbench.OwnerReference;
import com.example.agentweb.domain.workbench.RunMode;
import com.example.agentweb.domain.workbench.Workbench;
import com.example.agentweb.domain.workbench.WorkbenchDomainException;
import com.example.agentweb.domain.workbench.WorkbenchErrorCode;
import com.example.agentweb.domain.workbench.WorkbenchId;
import com.example.agentweb.domain.workbench.WorkbenchRepository;
import com.example.agentweb.domain.workbench.delivery.StageRunInputRepository;
import com.example.agentweb.domain.workbench.stage.StageDeliveryContract;
import com.example.agentweb.domain.workbench.stage.WorkbenchStageDraftContent;
import com.example.agentweb.domain.workbench.stage.WorkbenchStageSnapshot;
import com.example.agentweb.domain.workbench.stage.ResolvedStageCapabilities;
import com.example.agentweb.domain.workbench.stage.StageCatalogEditor;
import com.example.agentweb.domain.workbench.stage.WorkbenchStageCatalog;
import com.example.agentweb.domain.workbench.stage.WorkbenchStageState;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.workspace.RepositoryScope;
import com.example.agentweb.domain.workspace.RepositorySelection;
import com.example.agentweb.domain.workspace.ResolvedRepository;
import com.example.agentweb.domain.workspace.WorkspaceSnapshotReference;
import com.example.agentweb.domain.workspace.WorkspaceTopology;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.util.Collections;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 有 inputKind 的阶段在无绑定输入时拒绝普通提交。
 *
 * @author alex
 * @since 2026-09-08
 */
@ExtendWith(MockitoExtension.class)
class WorkbenchStageRunStageInputRequiredTest {

    private static final Instant NOW = Instant.parse("2026-09-08T11:00:00Z");
    private static final OwnerReference OWNER =
            OwnerReference.of("owner-1", "Alex");

    @Mock private WorkbenchRunAvailability availability;
    @Mock private WorkbenchRepository workbenchRepository;
    @Mock private StageRunInputRepository stageRunInputRepository;
    @Mock private com.example.agentweb.domain.chat.SessionRepository sessionRepository;
    @Mock private WorkbenchStageHistoryQuery historyQuery;
    @Mock private WorkbenchContextManifestQuery contextManifestQuery;
    @Mock private com.example.agentweb.domain.workbench.stage
            .WorkbenchStageCapabilityResolver capabilityResolver;
    @Mock private com.example.agentweb.app.workbench.WorkspaceSnapshotIdGenerator
            snapshotIdGenerator;
    @Mock private com.example.agentweb.app.workbench.port.WorkspaceSnapshotGateway
            snapshotGateway;
    @Mock private com.example.agentweb.app.workbench.port
            .WorkspaceDevelopmentContextGateway developmentContextGateway;
    @Mock private com.example.agentweb.app.workbench.document.port
            .ScopedDocumentGateway documentGateway;
    @Mock private com.example.agentweb.domain.workbench
            .WorkbenchStageUploadedConversationAttachmentRepository
            stageAttachmentRepository;
    @Mock private com.example.agentweb.app.runtime.port.RuntimePreflightGateway
            preflightGateway;
    @Mock private com.example.agentweb.app.runtime.port.RuntimeProfileSelector
            profileSelector;
    @Mock private com.example.agentweb.app.chatrun.ChatRunIdGenerator runIdGenerator;
    @Mock private com.example.agentweb.app.workbench.port.WorkbenchTelemetry telemetry;
    @Mock private WorkbenchRunPreparationSettings settings;
    @Mock private Clock clock;
    @Mock private com.example.agentweb.domain.workbench.delivery
            .WorkbenchContextRevisionRepository revisionRepository;

    @InjectMocks
    private WorkbenchStageRunPreparationService service;

    @Test
    void should_RejectNormalSubmit_When_InputKindSetWithoutBinding_T7() {
        Workbench workbench = workbenchWithInputContract();
        when(workbenchRepository.findById(workbench.getId()))
                .thenReturn(Optional.of(workbench));
        when(stageRunInputRepository.findByGeneration(
                any(WorkbenchId.class), anyString(), anyLong()))
                .thenReturn(Optional.empty());
        when(clock.instant()).thenReturn(NOW);

        SubmitWorkbenchStageRunCommand command =
                new SubmitWorkbenchStageRunCommand(
                        workbench.getId(), "stage-design",
                        workbench.getVersion(), "idem-1",
                        "Design from scratch", RunMode.DISCUSS_READ_ONLY,
                        Collections.emptyList());

        WorkbenchDomainException failure = assertThrows(
                WorkbenchDomainException.class,
                () -> service.prepare(OWNER, command));

        assertEquals(WorkbenchErrorCode.STAGE_INPUT_REQUIRED, failure.getCode());
    }

    @Test
    void should_NotRequireBoundInput_When_LegacyStageHasNoContract() {
        Workbench workbench = workbenchWithoutContract();
        when(workbenchRepository.findById(workbench.getId()))
                .thenReturn(Optional.of(workbench));
        when(clock.instant()).thenReturn(NOW);
        when(sessionRepository.findById(anyString())).thenReturn(null);

        SubmitWorkbenchStageRunCommand command =
                new SubmitWorkbenchStageRunCommand(
                        workbench.getId(), "stage-design",
                        workbench.getVersion(), "idem-legacy",
                        "Free-form design", RunMode.DISCUSS_READ_ONLY,
                        Collections.emptyList());

        assertThrows(Exception.class, () -> service.prepare(OWNER, command));

        verify(stageRunInputRepository, never()).findByGeneration(
                any(WorkbenchId.class), anyString(), anyLong());
    }

    private Workbench workbenchWithoutContract() {
        WorkbenchStageCatalog catalog = WorkbenchStageCatalog.empty();
        StageCatalogEditor administrator =
                StageCatalogEditor.create("admin-1", "Admin");
        catalog.createDraft("solution-design",
                WorkbenchStageDraftContent.create(
                        20, "方案设计", "形成方案",
                        "Design exact aggregate boundaries.",
                        Set.of(RunMode.DISCUSS_READ_ONLY),
                        Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList(), null, null),
                administrator, NOW);
        WorkbenchStageSnapshot snapshot =
                WorkbenchStageSnapshot.fromPublishedRevision(
                        catalog.publishDraft(
                                "solution-design", catalog.getCatalogVersion(),
                                1L, new ResolvedStageCapabilities(
                                        Collections.emptyList(),
                                        Collections.emptyList(),
                                        Collections.emptyList()),
                                administrator, NOW.plusSeconds(1)));
        RepositorySelection selection = RepositorySelection.of(
                "agent-web", Collections.singletonList("agent-web"));
        RepositoryScope scope = RepositoryScope.create(
                "/workspace", selection,
                Collections.singletonList(
                        ResolvedRepository.fromVerifiedFacts(
                                "agent-web", "/workspace/agent-web",
                                CanonicalHashing.sha256("repo"), false)),
                8);
        Workbench workbench = Workbench.create(
                WorkbenchId.of("wb-legacy-free"), OWNER,
                "WB", "goal", AgentType.CODEX, "local",
                scope,
                new WorkspaceSnapshotReference(
                        "snap",
                        WorkspaceTopology.of("/workspace", selection).getTopologyHash(),
                        CanonicalHashing.sha256("state"),
                        1),
                Collections.singletonList(
                        WorkbenchStageState.initial("stage-design", snapshot)),
                NOW);
        workbench.bindStageConversation(
                "stage-design", "session-1", OWNER, 0L, NOW.plusSeconds(2));
        return workbench;
    }

    private Workbench workbenchWithInputContract() {
        WorkbenchStageCatalog catalog = WorkbenchStageCatalog.empty();
        StageCatalogEditor administrator =
                StageCatalogEditor.create("admin-1", "Admin");
        catalog.createDraft("solution-design",
                WorkbenchStageDraftContent.create(
                        20, "方案设计", "形成方案",
                        "Design exact aggregate boundaries.",
                        Set.of(RunMode.DISCUSS_READ_ONLY),
                        Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList(), null,
                        StageDeliveryContract.of(
                                StageDeliveryContract.REQUIREMENTS_V1,
                                StageDeliveryContract.TECHNICAL_DESIGN_V1)),
                administrator, NOW);
        WorkbenchStageSnapshot snapshot =
                WorkbenchStageSnapshot.fromPublishedRevision(
                        catalog.publishDraft(
                                "solution-design", catalog.getCatalogVersion(),
                                1L, new ResolvedStageCapabilities(
                                        Collections.emptyList(),
                                        Collections.emptyList(),
                                        Collections.emptyList()),
                                administrator, NOW.plusSeconds(1)));
        RepositorySelection selection = RepositorySelection.of(
                "agent-web", Collections.singletonList("agent-web"));
        RepositoryScope scope = RepositoryScope.create(
                "/workspace", selection,
                Collections.singletonList(
                        ResolvedRepository.fromVerifiedFacts(
                                "agent-web", "/workspace/agent-web",
                                CanonicalHashing.sha256("repo"), false)),
                8);
        Workbench workbench = Workbench.create(
                WorkbenchId.of("wb-input-required"), OWNER,
                "WB", "goal", AgentType.CODEX, "local",
                scope,
                new WorkspaceSnapshotReference(
                        "snap",
                        WorkspaceTopology.of("/workspace", selection).getTopologyHash(),
                        CanonicalHashing.sha256("state"),
                        1),
                Collections.singletonList(
                        WorkbenchStageState.initial("stage-design", snapshot)),
                NOW);
        workbench.bindStageConversation(
                "stage-design", "session-1", OWNER, 0L, NOW.plusSeconds(2));
        return workbench;
    }
}
