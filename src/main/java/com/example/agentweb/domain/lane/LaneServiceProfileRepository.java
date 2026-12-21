package com.example.agentweb.domain.lane;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Write-side repository port for {@link LaneServiceProfile}.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public interface LaneServiceProfileRepository {

    /**
     * Inserts a new service profile.
     *
     * @param profile service profile to insert
     */
    void save(LaneServiceProfile profile);

    /**
     * Updates an existing service profile.
     *
     * @param profile service profile to update
     */
    void update(LaneServiceProfile profile);

    /**
     * Finds a service profile by its unique identifier.
     *
     * @param serviceId service ID
     * @return matching profile if present
     */
    Optional<LaneServiceProfile> findById(String serviceId);

    /**
     * Lists all registered service profiles ordered by {@code service_id}.
     *
     * @return list of profiles
     */
    List<LaneServiceProfile> findAll();

    /**
     * Loads profiles for the given service IDs.
     *
     * @param serviceIds service IDs
     * @return matching profiles
     */
    List<LaneServiceProfile> findByIds(Collection<String> serviceIds);

    /**
     * Deletes a service profile by ID.
     *
     * @param serviceId service ID
     * @return {@code true} if a row was deleted
     */
    boolean deleteById(String serviceId);
}
