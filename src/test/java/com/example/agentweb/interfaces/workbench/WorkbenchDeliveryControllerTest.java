package com.example.agentweb.interfaces.workbench;

import com.example.agentweb.app.workbench.WorkbenchWriteGate;
import com.example.agentweb.app.workbench.delivery.WorkbenchDeliveryQueryAppService;
import com.example.agentweb.app.workbench.delivery.WorkbenchDeliveryRevisionAppService;
import com.example.agentweb.app.workbench.handoff.WorkbenchDeliveryHandoffAppService;
import com.example.agentweb.domain.auth.CurrentUserProvider;
import com.example.agentweb.domain.workbench.OwnerReference;
import com.example.agentweb.domain.workbench.WorkbenchDomainException;
import com.example.agentweb.domain.workbench.WorkbenchErrorCode;
import com.example.agentweb.domain.workbench.WorkbenchId;
import com.example.agentweb.domain.workbench.delivery.WorkbenchContextCandidate;
import com.example.agentweb.domain.workbench.stage.StageDeliveryContract;
import com.example.agentweb.interfaces.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T11：交付 API Owner 边界与统一不存在投影。
 *
 * @author alex
 * @since 2026-09-08
 */
@WebMvcTest(WorkbenchDeliveryController.class)
@Import({GlobalExceptionHandler.class, WorkbenchExceptionHandler.class})
class WorkbenchDeliveryControllerTest {

    private static final String OWNER_ID = "owner-a";
    private static final String OWNER_NAME = "Alex";
    private static final String WORKBENCH_ID = "wb-1";

    @Autowired
    private MockMvc mvc;

    @MockBean
    private WorkbenchDeliveryQueryAppService queryAppService;

    @MockBean
    private WorkbenchDeliveryRevisionAppService revisionAppService;

    @MockBean
    private WorkbenchDeliveryHandoffAppService handoffAppService;

    @MockBean
    private CurrentUserProvider currentUserProvider;

    @MockBean
    private WorkbenchWriteGate writeGate;

    @BeforeEach
    void authenticate() {
        when(currentUserProvider.currentUserId()).thenReturn(OWNER_ID);
        when(currentUserProvider.currentUserName()).thenReturn(OWNER_NAME);
    }

    @Test
    void getDeliveryShouldProjectNotFound_When_CandidateMissing() throws Exception {
        when(queryAppService.findCandidate(
                eq(OwnerReference.of(OWNER_ID, OWNER_NAME)),
                eq(WorkbenchId.of(WORKBENCH_ID)),
                eq("cand-missing")))
                .thenReturn(Optional.empty());

        mvc.perform(get("/api/workbenches/{id}/deliveries/{cid}",
                        WORKBENCH_ID, "cand-missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WORKBENCH_DELIVERY_NOT_FOUND"));

        verify(handoffAppService, never()).confirmAndHandoff(any(), any());
    }

    @Test
    void getDeliveryShouldProjectNotFound_When_OwnerDenied() throws Exception {
        when(queryAppService.findCandidate(any(), any(), any()))
                .thenThrow(new WorkbenchDomainException(
                        WorkbenchErrorCode.OWNER_REQUIRED, "not owner"));

        mvc.perform(get("/api/workbenches/{id}/deliveries/{cid}",
                        WORKBENCH_ID, "cand-1"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WORKBENCH_OWNER_REQUIRED"));

        verify(handoffAppService, never()).confirmAndHandoff(any(), any());
        verify(revisionAppService, never()).revise(any(), any());
    }

    @Test
    void createHandoffShouldNotCreateRun_When_CandidateMissing() throws Exception {
        when(queryAppService.findCandidate(any(), any(), any()))
                .thenReturn(Optional.empty());

        mvc.perform(post("/api/workbenches/{id}/handoffs", WORKBENCH_ID)
                        .header("Idempotency-Key", "idem-1")
                        .header("If-Match", "1")
                        .contentType("application/json")
                        .content("{\"candidateId\":\"cand-x\","
                                + "\"candidateVersion\":0,"
                                + "\"expectedContextVersion\":0,"
                                + "\"targetStageInstanceIdentifier\":\"stage-design\","
                                + "\"targetConversationGeneration\":1,"
                                + "\"runMode\":\"DISCUSS_READ_ONLY\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WORKBENCH_DELIVERY_NOT_FOUND"));

        verify(handoffAppService, never()).confirmAndHandoff(any(), any());
    }

    @Test
    void createHandoffShouldReturn409_When_RequirementsNotReady_T5() throws Exception {
        WorkbenchContextCandidate candidate =
                WorkbenchContextCandidate.collectDraft(
                        "cand-block", WorkbenchId.of(WORKBENCH_ID), "art-1",
                        "stage-a", "run-1",
                        StageDeliveryContract.REQUIREMENTS_V1, "t", "s",
                        "{\"goal\":\"x\",\"scope\":{\"included\":[\"a\"],"
                                + "\"excluded\":[]},\"requirements\":[],"
                                + "\"scenarios\":[],\"constraints\":[],"
                                + "\"openQuestions\":[]}",
                        "#", "managed-markdown@1",
                        java.time.Instant.parse("2026-09-08T12:00:00Z"));
        when(queryAppService.findCandidate(any(), any(), eq("cand-block")))
                .thenReturn(Optional.of(candidate));
        when(handoffAppService.confirmAndHandoff(any(), any()))
                .thenThrow(new WorkbenchDomainException(
                        WorkbenchErrorCode.REQUIREMENTS_NOT_READY,
                        "blocking business question remains open"));

        mvc.perform(post("/api/workbenches/{id}/handoffs", WORKBENCH_ID)
                        .header("Idempotency-Key", "idem-block")
                        .header("If-Match", "1")
                        .contentType("application/json")
                        .content("{\"candidateId\":\"cand-block\","
                                + "\"candidateVersion\":0,"
                                + "\"expectedContextVersion\":0,"
                                + "\"targetStageInstanceIdentifier\":\"stage-design\","
                                + "\"targetConversationGeneration\":1,"
                                + "\"runMode\":\"DISCUSS_READ_ONLY\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REQUIREMENTS_NOT_READY"));
    }

    @Test
    void getHandoffShouldProjectNotFound_When_Missing() throws Exception {
        when(handoffAppService.findHandoff(any(), any(), eq("h-missing")))
                .thenReturn(Optional.empty());

        mvc.perform(get("/api/workbenches/{id}/handoffs/{hid}",
                        WORKBENCH_ID, "h-missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WORKBENCH_DELIVERY_NOT_FOUND"));
    }

    @Test
    void getArtifactShouldProjectNotFound_When_RevisionMissing() throws Exception {
        when(queryAppService.findRevision(
                any(), eq(WorkbenchId.of(WORKBENCH_ID)), eq("art-1"), eq(1L)))
                .thenReturn(Optional.empty());

        mvc.perform(get("/api/workbenches/{id}/artifacts/{aid}/revisions/{rev}",
                        WORKBENCH_ID, "art-1", 1))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WORKBENCH_DELIVERY_NOT_FOUND"));

        verify(handoffAppService, never()).confirmAndHandoff(any(), any());
    }
}
