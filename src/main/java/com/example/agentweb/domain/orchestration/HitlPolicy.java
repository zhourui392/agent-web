package com.example.agentweb.domain.orchestration;

/**
 * Human-in-the-loop pause policy frozen on a {@code STATE_MACHINE} plan at creation time.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public enum HitlPolicy {
    /** Pause for clarifications and design approval only when design is required. */
    TIERED,
    /** Skip design approval pause after automated verification passes. */
    AUTO,
    /** Always pause for human confirmation before execution begins. */
    CONSERVATIVE
}
