package com.example.agentweb.domain.lane;

/**
 * Raised when a lane operation conflicts with current state or active references.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public class LaneConflictException extends RuntimeException {

    /**
     * Creates a conflict exception.
     *
     * @param message diagnostic summary
     */
    public LaneConflictException(String message) {
        super(message);
    }
}
