package com.example.agentweb.infra.workbench;

import com.example.agentweb.app.chatrun.ChatRunEventAppender;
import com.example.agentweb.app.chatrun.ChatRunEventHub;
import com.example.agentweb.app.chatrun.ChatRunLauncher;
import com.example.agentweb.app.chatrun.ChatRunQueryService;
import com.example.agentweb.app.chatrun.ChatRunStreamSettings;
import com.example.agentweb.app.common.AfterCommitExecutor;
import com.example.agentweb.app.runtime.port.RuntimeSelection;
import com.example.agentweb.app.runtime.port.RuntimeVersionPolicy;
import com.example.agentweb.app.workbench.run.PreparedWorkbenchStageRun;
import com.example.agentweb.app.workbench.run.SubmitWorkbenchStageRunCommand;
import com.example.agentweb.app.workbench.run.TransactionalWorkbenchRunSubmissionExecutor;
import com.example.agentweb.app.workbench.run.WorkbenchStageRunSubmissionCommitter;
import com.example.agentweb.domain.auth.CurrentUserProvider;
import com.example.agentweb.domain.capability.ResolvedCapabilityBinding;
import com.example.agentweb.domain.chat.ChatSession;
import com.example.agentweb.domain.chatrun.RepositoryChatRunActivityGuard;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.shared.CanonicalHashing;
import com.example.agentweb.domain.workbench.PromptPartSnapshot;
import com.example.agentweb.domain.workbench.RunMode;
import com.example.agentweb.domain.workbench.RuntimeEnforcementSnapshot;
import com.example.agentweb.domain.workbench.UploadedAttachmentPolicy;
import com.example.agentweb.domain.workbench.VerifiedWorkbenchStageRunAttachmentSet;
import com.example.agentweb.domain.workbench.Workbench;
import com.example.agentweb.domain.workbench.WorkbenchId;
import com.example.agentweb.domain.workbench.WorkbenchPromptHistoryDelivery;
import com.example.agentweb.domain.workbench.WorkbenchRunPromptPayload;
import com.example.agentweb.domain.workbench.WorkbenchStageRunPromptPayloadRepository;
import com.example.agentweb.domain.workbench.WorkbenchStageRunSnapshot;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContext;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidate;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextRevision;
import com.example.agentweb.domain.workbench.handoff.WorkbenchDeliveryHandoff;
import com.example.agentweb.domain.workbench.stage.ResolvedStageCapabilities;
import com.example.agentweb.domain.workbench.stage.StageCatalogEditor;
import com.example.agentweb.domain.workbench.stage.StageDeliveryContract;
import com.example.agentweb.domain.workbench.stage.WorkbenchStageCatalog;
import com.example.agentweb.domain.workbench.stage.WorkbenchStageDraftContent;
import com.example.agentweb.domain.workbench.stage.WorkbenchStageSnapshot;
import com.example.agentweb.domain.workbench.stage.WorkbenchStageState;
import com.example.agentweb.domain.workspace.SnapshotPurpose;
import com.example.agentweb.domain.workspace.WorkspaceSnapshot;
import com.example.agentweb.infra.chat.SqliteSessionRepo;
import com.example.agentweb.infra.chatrun.SqliteChatRunEventStore;
import com.example.agentweb.infra.chatrun.SqliteChatRunRepository;
import com.example.agentweb.infra.database.SqliteInitializer;
import com.example.agentweb.infra.workbench.delivery.SqliteWorkbenchContextCandidateRepository;
import com.example.agentweb.infra.workbench.delivery.SqliteWorkbenchContextRepository;
import com.example.agentweb.infra.workbench.delivery.SqliteWorkbenchContextRevisionRepository;
import com.example.agentweb.infra.workbench.delivery.SqliteWorkbenchDeliveryHandoffRepository;
import com.example.agentweb.infra.workspace.SqliteWorkspaceSnapshotRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static com.example.agentweb.infra.workbench.WorkbenchPersistenceFixtures.NOW;
import static com.example.agentweb.infra.workbench.WorkbenchPersistenceFixtures.OWNER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * T9：交接事务内发布／handoff 与 Run 同滚；Prompt 冲突不得留下成果或交接。
 *
 * @author alex
 * @since 2026-09-08
 */
class WorkbenchDeliveryHandoffTransactionTest {

    private static final WorkbenchId WORKBENCH_ID =
            WorkbenchId.of("workbench-handoff-tx");
    private static final String STAGE_INSTANCE_IDENTIFIER = "stage-design";
    private static final String SESSION_IDENTIFIER = "stage-session-handoff";
    private static final Instant COMMIT_TIME = NOW.plusSeconds(20);
    private static final String CANDIDATE_ID = "cand-tx-1";
    private static final String ARTIFACT_ID = "art-tx-1";
    private static final String HANDOFF_ID = "handoff-tx-1";

    @TempDir
    Path temporaryDirectory;

    private SQLiteDataSource dataSource;
    private JdbcTemplate jdbcTemplate;
    private WorkbenchPersistenceFixtures.WorkspaceFixture workspace;
    private WorkbenchStageSnapshot stageSnapshot;
    private SqliteWorkbenchRepository workbenchRepository;
    private SqliteWorkspaceSnapshotRepository workspaceSnapshotRepository;
    private SqliteWorkbenchStageRunSnapshotRepository snapshotRepository;
    private SqliteSessionRepo sessionRepository;
    private SqliteChatRunRepository runRepository;
    private SqliteWorkbenchContextRepository contextRepository;
    private SqliteWorkbenchContextCandidateRepository candidateRepository;
    private SqliteWorkbenchContextRevisionRepository revisionRepository;
    private SqliteWorkbenchDeliveryHandoffRepository handoffRepository;
    private ChatRunEventHub eventHub;
    private ChatRunLauncher launcher;
    private ChatRunQueryService runQueryService;
    private ChatRunStreamSettings streamSettings;
    private long initialWorkbenchVersion;

    @BeforeEach
    void setUp() throws Exception {
        SQLiteConfig configuration = new SQLiteConfig();
        configuration.enforceForeignKeys(true);
        dataSource = new SQLiteDataSource(configuration);
        dataSource.setUrl("jdbc:sqlite:" + temporaryDirectory.resolve(
                "workbench-handoff-tx.db"));
        jdbcTemplate = new JdbcTemplate(dataSource);
        new SqliteInitializer(jdbcTemplate).init();
        workspace = WorkbenchPersistenceFixtures.persistWorkspace(
                jdbcTemplate, temporaryDirectory, "workbench-handoff-tx-snap");
        stageSnapshot = stageSnapshot();
        Workbench workbench = Workbench.create(
                WORKBENCH_ID, OWNER, "Handoff Workbench",
                "Complete Stage", AgentType.CODEX, "local",
                workspace.scope(), workspace.snapshot().reference(),
                Collections.singletonList(WorkbenchStageState.initial(
                        STAGE_INSTANCE_IDENTIFIER, stageSnapshot)), NOW);
        workbench.bindStageConversation(
                STAGE_INSTANCE_IDENTIFIER, SESSION_IDENTIFIER,
                OWNER, 0L, NOW.plusSeconds(1));
        initialWorkbenchVersion = workbench.getVersion();
        workbenchRepository = new SqliteWorkbenchRepository(jdbcTemplate);
        workbenchRepository.add(workbench);

        sessionRepository = new SqliteSessionRepo(
                jdbcTemplate,
                new CurrentUserProvider(() -> Optional.empty()));
        ChatSession session = ChatSession.createWorkbenchStage(
                SESSION_IDENTIFIER, AgentType.CODEX,
                workspace.scope().primaryRepository().getRepositoryRoot(),
                contextIdentifier(), OWNER.getOwnerId(), OWNER.getOwnerName(),
                NOW.plusSeconds(1));
        session.setEnv("local");
        sessionRepository.saveSession(session);

        workspaceSnapshotRepository =
                new SqliteWorkspaceSnapshotRepository(jdbcTemplate);
        snapshotRepository =
                new SqliteWorkbenchStageRunSnapshotRepository(jdbcTemplate);
        runRepository = new SqliteChatRunRepository(jdbcTemplate);
        contextRepository = new SqliteWorkbenchContextRepository(jdbcTemplate);
        candidateRepository =
                new SqliteWorkbenchContextCandidateRepository(jdbcTemplate);
        revisionRepository =
                new SqliteWorkbenchContextRevisionRepository(jdbcTemplate);
        handoffRepository =
                new SqliteWorkbenchDeliveryHandoffRepository(jdbcTemplate);
        eventHub = mock(ChatRunEventHub.class);
        launcher = mock(ChatRunLauncher.class);
        runQueryService = mock(ChatRunQueryService.class);
        streamSettings = mock(ChatRunStreamSettings.class);
        when(runQueryService.countActiveRuns()).thenReturn(0L);
        when(streamSettings.getMaxActiveRuns()).thenReturn(8);
        seedDraftCandidate();
    }

    @Test
    void should_RollBackPublishAndHandoff_When_PromptInsertConflicts_T9() {
        PreparedWorkbenchStageRun prepared = preparedRun("stage-run-handoff-fail");
        String readyHash = candidateRepository.findById(CANDIDATE_ID)
                .orElseThrow().getContentHash();

        assertThrows(IllegalStateException.class, () -> committer(
                insertThenConflictPromptRepository()).commit(
                OWNER, prepared,
                () -> {
                    WorkbenchContext context = contextRepository
                            .findByWorkbenchId(WORKBENCH_ID).orElseThrow();
                    WorkbenchContextCandidate fresh = candidateRepository
                            .findById(CANDIDATE_ID).orElseThrow();
                    long before = context.getVersion();
                    WorkbenchContextRevision revision =
                            context.publishManagedRevision(
                                    fresh, 1L, OWNER, COMMIT_TIME, before);
                    contextRepository.update(context, before);
                    candidateRepository.update(fresh, 0L);
                    revisionRepository.insert(revision);
                },
                runId -> handoffRepository.insert(WorkbenchDeliveryHandoff.submit(
                        HANDOFF_ID, WORKBENCH_ID, ARTIFACT_ID, 1L, readyHash,
                        STAGE_INSTANCE_IDENTIFIER, 1L,
                        CanonicalHashing.sha256("fp-tx"),
                        "idem-handoff-tx", runId, OWNER, COMMIT_TIME))));

        assertEquals(Integer.valueOf(0), count(
                "SELECT COUNT(*) FROM workbench_stage_handoff"));
        assertEquals(Integer.valueOf(0), count(
                "SELECT COUNT(*) FROM workbench_context_revision"));
        assertEquals(Long.valueOf(0L), jdbcTemplate.queryForObject(
                "SELECT version FROM workbench_context WHERE workbench_id=?",
                Long.class, WORKBENCH_ID.getValue()));
        assertEquals("DRAFT", jdbcTemplate.queryForObject(
                "SELECT status FROM workbench_context_candidate "
                        + "WHERE candidate_id=?",
                String.class, CANDIDATE_ID));
        assertEquals(Integer.valueOf(0), count(
                "SELECT COUNT(*) FROM chat_run WHERE id=?",
                prepared.getSnapshot().getRunId()));
        assertEquals(Long.valueOf(initialWorkbenchVersion),
                jdbcTemplate.queryForObject(
                        "SELECT version FROM workbench WHERE id=?",
                        Long.class, WORKBENCH_ID.getValue()));
        verifyNoInteractions(eventHub, launcher);
    }

    private void seedDraftCandidate() {
        contextRepository.insert(WorkbenchContext.createEmpty(WORKBENCH_ID));
        jdbcTemplate.execute((java.sql.Connection connection) -> {
            try (java.sql.Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA foreign_keys=OFF");
                statement.execute(
                        "INSERT INTO chat_run("
                                + "id, session_id, user_message_id, "
                                + "assistant_message_id, idempotency_key, "
                                + "recall_enabled, run_origin, origin_reference, "
                                + "execution_context_id, status, last_event_seq, "
                                + "exit_code, failure_code, error_message, "
                                + "created_at, started_at, cancel_requested_at, "
                                + "finished_at, updated_at, version) "
                                + "VALUES ('run-src-tx','"
                                + SESSION_IDENTIFIER
                                + "',1,NULL,'idem-src',0,'WORKBENCH',"
                                + "'" + contextIdentifier() + "',"
                                + "'" + contextIdentifier() + "',"
                                + "'SUCCEEDED',0,0,NULL,NULL,1,1,NULL,1,1,0)");
            }
            return null;
        });
        String json = "{\"goal\":\"Ship\",\"scope\":{\"included\":[\"a\"],"
                + "\"excluded\":[]},\"requirements\":[{\"id\":\"R1\","
                + "\"description\":\"d\",\"decisionStatus\":\"PROPOSED\"}],"
                + "\"scenarios\":[{\"id\":\"S1\",\"requirementIds\":[\"R1\"],"
                + "\"given\":\"g\",\"when\":\"w\",\"then\":\"t\"}],"
                + "\"constraints\":[],\"openQuestions\":[]}";
        candidateRepository.insert(WorkbenchContextCandidate.collectDraft(
                CANDIDATE_ID, WORKBENCH_ID, ARTIFACT_ID, "stage-analysis",
                "run-src-tx", StageDeliveryContract.REQUIREMENTS_V1,
                "Requirements", "summary", json, "#", "managed-markdown@1",
                NOW));
    }

    private WorkbenchStageRunSubmissionCommitter committer(
            WorkbenchStageRunPromptPayloadRepository prompts) {
        ChatRunEventAppender eventAppender = new ChatRunEventAppender(
                runRepository, new SqliteChatRunEventStore(jdbcTemplate),
                eventHub, new AfterCommitExecutor());
        return new WorkbenchStageRunSubmissionCommitter(
                workbenchRepository, workspaceSnapshotRepository,
                snapshotRepository, prompts,
                new SqliteWorkbenchStageUploadedConversationAttachmentRepository(
                        jdbcTemplate),
                UploadedAttachmentPolicy.standard(
                        10 * 1024 * 1024L, 16,
                        Duration.ofHours(24), Duration.ofHours(2)),
                sessionRepository, runRepository, eventAppender, launcher,
                new RepositoryChatRunActivityGuard(runRepository),
                runQueryService, streamSettings,
                new TransactionalWorkbenchRunSubmissionExecutor(
                        new DataSourceTransactionManager(dataSource)),
                Clock.fixed(COMMIT_TIME, ZoneOffset.UTC));
    }

    private WorkbenchStageRunPromptPayloadRepository
            insertThenConflictPromptRepository() {
        WorkbenchStageRunPromptPayloadRepository prompts = mock(
                WorkbenchStageRunPromptPayloadRepository.class);
        org.mockito.Mockito.doAnswer(invocation -> {
            WorkbenchRunPromptPayload payload = invocation.getArgument(0);
            jdbcTemplate.update(
                    "INSERT INTO workbench_stage_run_prompt_payload("
                            + "run_id, final_prompt, prompt_hash, "
                            + "history_delivery, created_at) VALUES (?,?,?,?,?)",
                    payload.getRunId(), payload.getFinalPrompt(),
                    payload.getPromptHash(),
                    payload.getHistoryDelivery().name(),
                    payload.getCreatedAt().toEpochMilli());
            throw new IllegalStateException("prompt conflict injected");
        }).when(prompts).add(org.mockito.ArgumentMatchers.any());
        return prompts;
    }

    private PreparedWorkbenchStageRun preparedRun(String runIdentifier) {
        SubmitWorkbenchStageRunCommand command =
                new SubmitWorkbenchStageRunCommand(
                        WORKBENCH_ID, STAGE_INSTANCE_IDENTIFIER,
                        initialWorkbenchVersion,
                        "submission-" + runIdentifier,
                        "完成动态阶段", RunMode.DISCUSS_READ_ONLY,
                        Collections.emptyList());
        Instant snapshotTime = NOW.plusSeconds(15);
        WorkspaceSnapshot runStartSnapshot = WorkspaceSnapshot.capture(
                "run-start-" + runIdentifier,
                SnapshotPurpose.of("WORKBENCH_RUN_START"),
                workspace.snapshot().getTopology(),
                workspace.snapshot().getRepositories(),
                Collections.emptyList(),
                snapshotTime.minusMillis(1), snapshotTime);
        WorkbenchRunPromptPayload prompt = WorkbenchRunPromptPayload.freeze(
                runIdentifier, "规则\n\n" + command.getMessage(),
                WorkbenchPromptHistoryDelivery.PROMPT_PREFIX,
                snapshotTime);
        ResolvedCapabilityBinding capability =
                ResolvedCapabilityBinding.resolve(
                        "stage-policy@1", "solution-design", "1",
                        stageSnapshot.getSnapshotHash(),
                        Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList(), Collections.emptyList(),
                        "m0-2026-07-22");
        RuntimeSelection runtimeSelection = new RuntimeSelection(
                AgentType.CODEX, RuntimeVersionPolicy.exact("0.42.0"));
        WorkbenchStageRunSnapshot snapshot =
                WorkbenchStageRunSnapshot.create(
                        runIdentifier, WORKBENCH_ID,
                        STAGE_INSTANCE_IDENTIFIER, stageSnapshot,
                        command.getIdempotencyKey(),
                        command.getRequestHash(), command.getRunMode(),
                        workspace.scope(), runStartSnapshot.reference(),
                        capability, null, 0L,
                        WorkbenchPersistenceFixtures.HASH_A,
                        Collections.emptyList(),
                        Collections.singletonList(PromptPartSnapshot.of(
                                "USER_INPUT", "owner",
                                WorkbenchPersistenceFixtures.HASH_B,
                                command.getMessage().length())),
                        prompt.getPromptHash(),
                        RuntimeEnforcementSnapshot.forRun(
                                "CODEX", "0.42.0",
                                workspace.scope().getScopeHash(),
                                workspace.scope().getPrimaryRepositoryKey(),
                                RunMode.DISCUSS_READ_ONLY,
                                Collections.emptyList(),
                                1800L, 8_388_608L,
                                runtimeSelection.canonicalSelectionHash()),
                        Collections.emptyList(), Collections.emptyList(),
                        snapshotTime);
        return PreparedWorkbenchStageRun.of(
                command, snapshot, runStartSnapshot, prompt,
                VerifiedWorkbenchStageRunAttachmentSet.empty(),
                runtimeSelection);
    }

    private WorkbenchStageSnapshot stageSnapshot() {
        WorkbenchStageCatalog catalog = WorkbenchStageCatalog.empty();
        catalog.createDraft(
                "solution-design",
                WorkbenchStageDraftContent.create(
                        20, "方案设计", "阶段说明",
                        "Follow frozen Stage rules.",
                        Set.of(RunMode.DISCUSS_READ_ONLY),
                        Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList()),
                StageCatalogEditor.create("admin-1", "Admin"), NOW);
        return WorkbenchStageSnapshot.fromPublishedRevision(
                catalog.publishDraft(
                        "solution-design", catalog.getCatalogVersion(), 1L,
                        new ResolvedStageCapabilities(
                                Collections.emptyList(),
                                Collections.emptyList(),
                                Collections.emptyList()),
                        StageCatalogEditor.create("admin-1", "Admin"),
                        NOW.plusSeconds(1)));
    }

    private String contextIdentifier() {
        return "workbench:" + WORKBENCH_ID.getValue()
                + ":stage:" + STAGE_INSTANCE_IDENTIFIER + ":gen:1";
    }

    private Integer count(String sql, Object... args) {
        return jdbcTemplate.queryForObject(sql, Integer.class, args);
    }
}
