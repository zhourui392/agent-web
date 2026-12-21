package com.example.agentweb.domain.lane;

/**
 * Raised when a caller lacks privileges for a requested lane action (e.g., non-admin force release).
 *
 * @author zhourui
 * @since 2026-12-20
 */
public class LaneForbiddenException extends RuntimeException {

    /**
     * Creates a forbidden exception.
     *
     * @param message diagnostic summary
     */
    public LaneForbiddenException(String message) {
        super(message);
    }
}
