package com.example.agentweb.app.orchestration;

import com.example.agentweb.app.chatrun.ChatRunRecoveryObserver;
import com.example.agentweb.app.orchestration.port.OrchestrationLeasePort;
import com.example.agentweb.domain.chatrun.ChatRun;
import com.example.agentweb.domain.chatrun.ChatRunId;
import com.example.agentweb.domain.chatrun.ChatRunRecoveryDecision;
import com.example.agentweb.domain.chatrun.ChatRunRepository;
import com.example.agentweb.domain.orchestration.AgentDelegation;
import com.example.agentweb.domain.orchestration.AgentDelegationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Recovery observer interrupting orphaned dynamic delegations when a parent run
 * is recovered or after a JVM restart, while preserving active isolated worktrees
 * for manual inspection or cleanup.
 *
 * @author zhourui
 * @since 2026-12-19
 */
@Component
public class OrchestrationRecoveryObserver implements ChatRunRecoveryObserver {

    private static final Logger LOG = LoggerFactory.getLogger(OrchestrationRecoveryObserver.class);

    private final OrchestrationLeasePort leasePort;
    private final DelegationStateStore stateStore;
    private final AgentDelegationRepository delegationRepository;
    private final ChatRunRepository runRepository;
    private final DelegationRuntimeCoordinator runtimeCoordinator;

    /**
     * Constructs the recovery observer.
     *
     * @param leasePort            orchestration lease store
     * @param stateStore           delegation state store
     * @param delegationRepository delegation repository
     * @param runRepository        parent chat run repository
     * @param runtimeCoordinator   live runtime coordinator
     */
    public OrchestrationRecoveryObserver(OrchestrationLeasePort leasePort,
                                         DelegationStateStore stateStore,
                                         AgentDelegationRepository delegationRepository,
                                         ChatRunRepository runRepository,
                                         DelegationRuntimeCoordinator runtimeCoordinator) {
        this.leasePort = leasePort;
        this.stateStore = stateStore;
        this.delegationRepository = delegationRepository;
        this.runRepository = runRepository;
        this.runtimeCoordinator = runtimeCoordinator;
    }

    @Override
    public void reconciled(ChatRun run, ChatRunRecoveryDecision decision) {
        if (run == null || decision == null) {
            return;
        }
        if (decision == ChatRunRecoveryDecision.INTERRUPT
                || decision == ChatRunRecoveryDecision.STOP_AND_INTERRUPT
                || decision == ChatRunRecoveryDecision.FINALIZE_TERMINATION) {
            String runId = run.getId().getValue();
            leasePort.revokeByRun(runId);
            int count = stateStore.interruptByParentRun(runId);
            if (count > 0) {
                LOG.info("orchestration-recovery-interrupted runId={} count={}", runId, count);
            }
        }
    }

    @Override
    public void failed(ChatRun run) {
        if (run != null) {
            leasePort.revokeByRun(run.getId().getValue());
        }
    }

    /**
     * Scans all non-terminal delegations and interrupts any whose parent run is
     * missing/terminal or whose runtime handle is not alive in this JVM.
     *
     * @return number of interrupted delegations
     */
    public int interruptOrphanDelegations() {
        int interrupted = 0;
        for (AgentDelegation del : delegationRepository.findAllNonTerminal()) {
            if (runtimeCoordinator.isLocallyActive(del.getId())) {
                Optional<ChatRun> parent = runRepository.findById(ChatRunId.of(del.getParentRunId()));
                if (parent.isPresent() && !parent.get().isTerminal()) {
                    continue;
                }
            }
            if (stateStore.interruptOrphanDelegation(del.getId())) {
                interrupted++;
            }
        }
        return interrupted;
    }
}
