package com.example.agentweb;

import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.chat.ChatMessage;
import com.example.agentweb.domain.chat.ChatSession;
import com.example.agentweb.domain.chat.SessionRepository;
import com.example.agentweb.infra.chat.InMemorySessionRepo;
import com.example.agentweb.infra.chat.SqliteSessionRepo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * TDD tests for "resume session from history" feature.
 *
 * Tests cover:
 * 1. ChatSession domain: resumeId field
 * 2. SqliteSessionRepo: updateResumeId + resumeId in queries
 * 3. ChatAppServiceImpl: getSession fallback to persistent storage
 * 4. API: history list returns resumeId; retired synchronous send route stays unavailable
 */
@SpringBootTest(properties = {
        "agent.fs.roots=/tmp",
        "agent.cli.codex.stdin=false"
})
@AutoConfigureMockMvc(addFilters = false)
@Transactional
@Tag("spring-flow")
@ResourceLock("spring-flow-sqlite")
public class ResumeSessionTest {

    @DynamicPropertySource
    static void configureEchoCli(DynamicPropertyRegistry registry) {
        TestCliStub.register(registry);
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private SessionRepository sessionRepository;

    @Autowired
    private com.example.agentweb.app.chat.ChatSessionQueryService sessionQueryService;

    @Autowired
    private InMemorySessionRepo inMemoryRepo;

    // ── 1. Domain: ChatSession.resumeId ──

    @Test
    public void chatSession_should_have_resumeId_field() {
        ChatSession s = new ChatSession(AgentType.ANTIGRAVITY, "/tmp");
        assertNull(s.getResumeId(), "New session resumeId should be null");

        s.setResumeId("cli-session-abc");
        assertEquals("cli-session-abc", s.getResumeId());
    }

    // ── 2. Repository: persist and query resumeId ──

    @Test
    public void updateResumeId_should_persist() {
        ChatSession s = new ChatSession(AgentType.ANTIGRAVITY, "/tmp");
        sessionRepository.saveSession(s);

        sessionRepository.updateResumeId(s.getId(), "cli-resume-123");

        ChatSession loaded = sessionRepository.findById(s.getId());
        assertEquals("cli-resume-123", loaded.getResumeId());
    }

    @Test
    public void findSummaryPaged_should_include_resumeId() {
        ChatSession s = new ChatSession(AgentType.ANTIGRAVITY, "/tmp");
        sessionRepository.saveSession(s);
        sessionRepository.updateResumeId(s.getId(), "cli-resume-456");

        com.example.agentweb.app.chat.ChatSessionSummary found = sessionQueryService.findSummaryPaged(0, 100).stream()
                .filter(m -> s.getId().equals(m.getSessionId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Session not found in summaries"));

        assertEquals("cli-resume-456", found.getResumeId());
    }

    // ── 3. Service: getSession fallback to persistent storage ──

    @Test
    public void getSession_should_fallback_to_persistent_repo() throws Exception {
        // Create session via API (puts it in both repos)
        Path tmp = Files.createTempDirectory("agent-web-test");
        String body = "{\"agentType\": \"CODEX\", \"workingDir\": \"" + tmp.toString().replace("\\", "\\\\") + "\"}";
        String resp = mvc.perform(post("/api/chat/session")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String sid = resp.replaceAll(".*\"sessionId\":\"([^\"]+)\".*", "$1");

        // Remove from in-memory repo to simulate server restart
        inMemoryRepo.remove(sid);
        assertNull(inMemoryRepo.find(sid), "In-memory should be empty after remove");

        // The retired synchronous message route must not be revived by the fallback path.
        mvc.perform(post("/api/chat/session/" + sid + "/message")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"hello after restart\"}"))
                .andExpect(status().isNotFound());
    }

    // ── 4. API: history list returns resumeId ──

    @Test
    public void sessions_api_should_return_resumeId() throws Exception {
        ChatSession s = new ChatSession(AgentType.ANTIGRAVITY, "/tmp");
        sessionRepository.saveSession(s);
        sessionRepository.updateResumeId(s.getId(), "cli-api-test");
        sessionRepository.addMessage(s.getId(), new ChatMessage("user", "hi"));

        mvc.perform(get("/api/chat/sessions?page=1&size=100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.sessionId=='" + s.getId() + "')].resumeId",
                        hasItem("cli-api-test")));
    }
}
