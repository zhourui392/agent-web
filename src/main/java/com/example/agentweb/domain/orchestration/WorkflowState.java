package com.example.agentweb.domain.orchestration;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Explicit 17-state lifecycle for backend-driven {@code STATE_MACHINE} orchestration plans.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public enum WorkflowState {
    /** Initial persisted state before first automated dispatch. */
    CREATED,
    /** Analyzing requirement scope and detecting ambiguities. */
    CLARIFYING,
    /** Parked awaiting user answers to clarification questions. */
    WAITING_CLARIFICATION,
    /** Read-only codebase investigation and exemption evaluation. */
    RESEARCHING,
    /** Generating technical design artifact. */
    DESIGNING,
    /** Running gate checks and independent design review. */
    DESIGN_VERIFYING,
    /** Parked awaiting user approval or rejection of design. */
    WAITING_DESIGN_APPROVAL,
    /** Decomposing work into an acyclic TaskUnit DAG. */
    SPLITTING_TASKS,
    /** Allocating Lane slot, ports, vibe-tag, and multi-repo worktrees. */
    PROVISIONING_LANE,
    /** Implementing and reviewing isolated secondary-worktree units. */
    EXECUTING_UNITS,
    /** Running tiered L0/L1/L2 checks, auto-fix loop, and independent verifier. */
    TESTING_VERIFYING,
    /** Compiling the one-page final delivery report. */
    REPORTING,
    /** Parked awaiting final user acceptance or rework. */
    READY_FOR_REVIEW,
    /** Parked awaiting human guidance after retry exhaustion or ambiguity. */
    NEEDS_INTERVENTION,
    /** Terminal state after user acceptance completes the task. */
    COMPLETED,
    /** Terminal state after user or operator cancels the task. */
    CANCELLED,
    /** Terminal unrecoverable failure state. */
    FAILED;

    private static final Set<WorkflowState> TERMINAL_STATES = EnumSet.of(
            COMPLETED, CANCELLED, FAILED);
    private static final Set<WorkflowState> READ_ONLY_PHASES = EnumSet.of(
            CLARIFYING, RESEARCHING, DESIGNING, DESIGN_VERIFYING, SPLITTING_TASKS, REPORTING);
    private static final Set<WorkflowState> SIDE_EFFECT_PHASES = EnumSet.of(
            PROVISIONING_LANE, EXECUTING_UNITS, TESTING_VERIFYING);
    private static final Set<WorkflowState> HUMAN_WAIT_STATES = EnumSet.of(
            WAITING_CLARIFICATION, WAITING_DESIGN_APPROVAL, READY_FOR_REVIEW, NEEDS_INTERVENTION);
    private static final Set<WorkflowState> RESUME_TARGETS = EnumSet.of(
            CLARIFYING, DESIGNING, EXECUTING_UNITS, TESTING_VERIFYING);
    private static final Map<WorkflowState, Set<WorkflowState>> TRANSITIONS = buildTransitions();

    /**
     * Returns whether this state is terminal.
     *
     * @return {@code true} for {@code COMPLETED}, {@code CANCELLED}, or {@code FAILED}
     */
    public boolean isTerminal() {
        return TERMINAL_STATES.contains(this);
    }

    /**
     * Returns whether this state executes read-only analysis safe for restart redispatch.
     *
     * @return {@code true} for read-only stages
     */
    public boolean isReadOnlyPhase() {
        return READ_ONLY_PHASES.contains(this);
    }

    /**
     * Returns whether this state performs side effects requiring conservative recovery.
     *
     * @return {@code true} for lane provisioning, coding, or verification execution
     */
    public boolean isSideEffectPhase() {
        return SIDE_EFFECT_PHASES.contains(this);
    }

    /**
     * Returns whether this state is parked awaiting user action.
     *
     * @return {@code true} when awaiting clarification, approval, review, or intervention
     */
    public boolean isWaitingForHuman() {
        return HUMAN_WAIT_STATES.contains(this);
    }

    /**
     * Returns whether this state is a valid target when resuming from {@link #NEEDS_INTERVENTION}.
     *
     * @return {@code true} if allowed as an intervention resume target
     */
    public boolean isResumeTarget() {
        return RESUME_TARGETS.contains(this);
    }

    /**
     * Checks whether transitioning from this state to {@code target} is legal.
     *
     * @param target desired next state
     * @return {@code true} if the edge is permitted
     */
    public boolean canTransitionTo(WorkflowState target) {
        if (target == null || isTerminal()) {
            return false;
        }
        return TRANSITIONS.getOrDefault(this, Set.of()).contains(target);
    }

    /**
     * Returns the immutable set of allowed target states when resuming from intervention.
     *
     * @return allowed resume targets
     */
    public static Set<WorkflowState> resumeTargets() {
        return EnumSet.copyOf(RESUME_TARGETS);
    }

    private static Map<WorkflowState, Set<WorkflowState>> buildTransitions() {
        Map<WorkflowState, Set<WorkflowState>> map = new EnumMap<>(WorkflowState.class);
        map.put(CREATED, EnumSet.of(CLARIFYING, CANCELLED));
        map.put(CLARIFYING, EnumSet.of(WAITING_CLARIFICATION, RESEARCHING, NEEDS_INTERVENTION, CANCELLED));
        map.put(WAITING_CLARIFICATION, EnumSet.of(CLARIFYING, CANCELLED));
        map.put(RESEARCHING, EnumSet.of(DESIGNING, SPLITTING_TASKS, NEEDS_INTERVENTION, CANCELLED));
        map.put(DESIGNING, EnumSet.of(DESIGN_VERIFYING, NEEDS_INTERVENTION, CANCELLED));
        map.put(DESIGN_VERIFYING, EnumSet.of(DESIGNING, WAITING_DESIGN_APPROVAL, SPLITTING_TASKS,
                NEEDS_INTERVENTION, CANCELLED));
        map.put(WAITING_DESIGN_APPROVAL, EnumSet.of(DESIGNING, SPLITTING_TASKS, CANCELLED));
        map.put(SPLITTING_TASKS, EnumSet.of(PROVISIONING_LANE, NEEDS_INTERVENTION, CANCELLED));
        map.put(PROVISIONING_LANE, EnumSet.of(EXECUTING_UNITS, NEEDS_INTERVENTION, CANCELLED));
        map.put(EXECUTING_UNITS, EnumSet.of(TESTING_VERIFYING, NEEDS_INTERVENTION, CANCELLED));
        map.put(TESTING_VERIFYING, EnumSet.of(EXECUTING_UNITS, REPORTING, NEEDS_INTERVENTION, CANCELLED));
        map.put(REPORTING, EnumSet.of(READY_FOR_REVIEW, NEEDS_INTERVENTION, CANCELLED));
        map.put(READY_FOR_REVIEW, EnumSet.of(COMPLETED, EXECUTING_UNITS, CANCELLED));
        map.put(NEEDS_INTERVENTION, EnumSet.of(CLARIFYING, DESIGNING, EXECUTING_UNITS,
                TESTING_VERIFYING, CANCELLED, FAILED));
        map.put(COMPLETED, EnumSet.noneOf(WorkflowState.class));
        map.put(CANCELLED, EnumSet.noneOf(WorkflowState.class));
        map.put(FAILED, EnumSet.noneOf(WorkflowState.class));
        return map;
    }
}
