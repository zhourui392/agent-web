package com.example.agentweb.domain.lane;

/**
 * Raised when reserving a lane collides with an active slot, {@code vibe-tag}, or plan constraint.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public class LaneSlotConflictException extends RuntimeException {

    /**
     * Creates a conflict exception.
     *
     * @param message diagnostic summary
     * @param cause   underlying persistence error
     */
    public LaneSlotConflictException(String message, Throwable cause) {
        super(message, cause);
    }
}
