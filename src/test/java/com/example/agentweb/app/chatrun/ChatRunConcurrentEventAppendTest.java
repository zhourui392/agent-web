package com.example.agentweb.app.chatrun;

import com.example.agentweb.app.common.AfterCommitExecutor;
import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.infra.chatrun.SqliteChatRunEventStore;
import com.example.agentweb.infra.chatrun.SqliteChatRunRepository;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * Verifies that SQLite {@code transaction_mode=IMMEDIATE} with WAL serializes concurrent
 * event appends to the same {@link ChatRun} without {@code SQLITE_BUSY_SNAPSHOT} or
 * optimistic-version conflicts.
 *
 * @author alex
 * @since 2026-12-20
 */
class ChatRunConcurrentEventAppendTest {

    private static final Instant NOW = Instant.parse("2026-12-20T01:00:00Z");
    private static final int THREAD_COUNT = 6;
    private static final int EVENTS_PER_THREAD = 10;

    @TempDir
    Path tempDir;

    private HikariDataSource dataSource;
    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;
    private SqliteChatRunRepository runRepository;
    private ChatRunEventAppender eventAppender;

    @BeforeEach
    void setUp() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:sqlite:" + tempDir.resolve("concurrent.db")
                + "?busy_timeout=5000&transaction_mode=IMMEDIATE");
        config.setDriverClassName("org.sqlite.JDBC");
        config.setMaximumPoolSize(THREAD_COUNT);
        config.setConnectionInitSql("PRAGMA foreign_keys=ON;");
        dataSource = new HikariDataSource(config);
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("PRAGMA journal_mode=WAL");
        createSchema();
        transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        runRepository = new SqliteChatRunRepository(jdbc);
        eventAppender = new ChatRunEventAppender(
                runRepository,
                new SqliteChatRunEventStore(jdbc),
                mock(ChatRunEventHub.class),
                new AfterCommitExecutor());
        ChatRun run = ChatRun.submit(
                ChatRunId.of("run-concurrent"), "session-1", 1L, "idem-1", NOW);
        run.start(NOW);
        runRepository.add(run);
    }

    @AfterEach
    void tearDown() {
        if (dataSource != null) {
            dataSource.close();
        }
    }

    @Test
    void concurrentAppendsToSameRunSucceedWithoutBusySnapshotErrors() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(THREAD_COUNT);
        CountDownLatch ready = new CountDownLatch(THREAD_COUNT);
        CountDownLatch start = new CountDownLatch(1);
        List<Throwable> errors = new CopyOnWriteArrayList<>();
        List<Future<?>> futures = new ArrayList<>();
        for (int worker = 0; worker < THREAD_COUNT; worker++) {
            int workerId = worker;
            futures.add(pool.submit(() -> appendLoop(workerId, ready, start, errors)));
        }
        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();
        for (Future<?> future : futures) {
            future.get(30, TimeUnit.SECONDS);
        }
        pool.shutdownNow();

        assertTrue(errors.isEmpty(), () -> "Unexpected errors: " + errors);
        ChatRun finalRun = runRepository.findById(ChatRunId.of("run-concurrent")).orElseThrow();
        long expected = THREAD_COUNT * EVENTS_PER_THREAD;
        assertEquals(expected, finalRun.getLastEventSeq());
        Integer rowCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM chat_run_event WHERE run_id='run-concurrent'", Integer.class);
        assertEquals((int) expected, rowCount);
    }

    private void appendLoop(int workerId,
                            CountDownLatch ready,
                            CountDownLatch start,
                            List<Throwable> errors) {
        ready.countDown();
        try {
            start.await(5, TimeUnit.SECONDS);
            for (int i = 0; i < EVENTS_PER_THREAD; i++) {
                int index = i;
                String payload = "{\"worker\":" + workerId + ",\"idx\":" + index + "}";
                transactions.executeWithoutResult(status -> {
                    ChatRun run = runRepository.findById(ChatRunId.of("run-concurrent"))
                            .orElseThrow();
                    eventAppender.appendToExistingRun(
                            run,
                            Collections.singletonList(new ChatRunEventDraft("delegation_delta", payload)),
                            NOW.plusMillis(index));
                });
            }
        } catch (Throwable ex) {
            errors.add(ex);
        }
    }

    private void createSchema() {
        jdbc.execute("CREATE TABLE chat_run (id TEXT PRIMARY KEY, session_id TEXT NOT NULL, "
                + "user_message_id INTEGER NOT NULL, assistant_message_id INTEGER, "
                + "idempotency_key TEXT NOT NULL, recall_enabled INTEGER NOT NULL, "
                + "run_origin TEXT NOT NULL DEFAULT 'CHAT', origin_reference TEXT, "
                + "execution_context_id TEXT, "
                + "status TEXT NOT NULL, last_event_seq INTEGER NOT NULL, exit_code INTEGER, "
                + "failure_code TEXT, error_message TEXT, created_at INTEGER NOT NULL, "
                + "started_at INTEGER, cancel_requested_at INTEGER, finished_at INTEGER, "
                + "updated_at INTEGER NOT NULL, version INTEGER NOT NULL)");
        jdbc.execute("CREATE TABLE chat_run_event (run_id TEXT NOT NULL, seq INTEGER NOT NULL, "
                + "event_type TEXT NOT NULL, payload TEXT NOT NULL, payload_size INTEGER NOT NULL, "
                + "created_at INTEGER NOT NULL, PRIMARY KEY(run_id, seq))");
    }
}
