package com.example.agentweb.app.orchestration;

import java.util.List;

/**
 * Read-side query service for dynamic role delegations associated with a chat session.
 *
 * @author zhourui
 * @since 2026-12-19
 */
public interface DelegationQueryService {

    /**
     * Lists dynamic delegations for every run belonging to the given session,
     * ordered by run creation time and delegation sequence number.
     *
     * @param sessionId target chat session ID
     * @return grouped delegation views per run, empty when the session has no delegations
     */
    List<OrchestrationViewModels.SessionRunDelegationsView> listBySession(String sessionId);
}
