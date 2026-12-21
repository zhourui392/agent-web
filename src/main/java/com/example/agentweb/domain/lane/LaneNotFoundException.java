package com.example.agentweb.domain.lane;

/**
 * Raised when a lane or lane service profile cannot be found (or is hidden by ownership isolation).
 *
 * @author zhourui
 * @since 2026-12-20
 */
public class LaneNotFoundException extends RuntimeException {

    /**
     * Creates a not-found exception.
     *
     * @param message diagnostic summary
     */
    public LaneNotFoundException(String message) {
        super(message);
    }
}
