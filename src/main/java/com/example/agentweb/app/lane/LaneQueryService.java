package com.example.agentweb.app.lane;

import com.example.agentweb.app.lane.LaneModels.LaneWorkspaceView;
import com.example.agentweb.domain.lane.LaneWorkspace;
import com.example.agentweb.domain.lane.LaneWorkspaceRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * Read-side query service returning active lane views scoped by owner or ADMIN role.
 *
 * @author zhourui
 * @since 2026-12-20
 */
@Service
public class LaneQueryService {

    private final LaneWorkspaceRepository laneRepository;

    /**
     * Constructs the query service.
     *
     * @param laneRepository lane workspace repository
     */
    public LaneQueryService(LaneWorkspaceRepository laneRepository) {
        this.laneRepository = laneRepository;
    }

    /**
     * Lists active lanes visible to the caller (all lanes for ADMIN, own lanes otherwise).
     *
     * @param userId  caller user ID
     * @param isAdmin whether caller has ADMIN role
     * @return list of lane views
     */
    public List<LaneWorkspaceView> listActiveLanes(String userId, boolean isAdmin) {
        return laneRepository.findActive().stream()
                .filter(lane -> isAdmin || lane.isOwnedBy(userId))
                .map(LaneWorkspaceView::from)
                .toList();
    }

    /**
     * Finds the active lane bound to an orchestration plan ID.
     *
     * @param planId plan ID
     * @return active lane view if present
     */
    public Optional<LaneWorkspaceView> findActiveByPlanId(String planId) {
        return laneRepository.findActiveByPlanId(planId).map(LaneWorkspaceView::from);
    }

    /**
     * Loads the active lane aggregate bound to an orchestration plan ID.
     *
     * @param planId plan ID
     * @return active lane aggregate if present
     */
    public Optional<LaneWorkspace> findActiveLaneByPlanId(String planId) {
        return laneRepository.findActiveByPlanId(planId);
    }
}
