package com.example.agentweb.domain.lane;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure domain allocator for minimum free lane slots, port-offset calculation,
 * and {@code portBase % 10} collision checks.
 *
 * @author zhourui
 * @since 2026-12-20
 */
public final class LaneSlotAllocator {

    private static final Pattern PORT_REF_PATTERN = Pattern.compile("\\{port:([^}]+)}");

    private LaneSlotAllocator() {
    }

    /**
     * Returns the smallest positive integer slot ({@code >= 1}) not present in {@code activeSlots}.
     *
     * @param activeSlots slots currently occupied by non-terminal lanes
     * @return minimum free slot
     */
    public static int findMinFreeSlot(Collection<Integer> activeSlots) {
        Set<Integer> used = new HashSet<>();
        if (activeSlots != null) {
            for (Integer slot : activeSlots) {
                if (slot != null && slot >= 1) {
                    used.add(slot);
                }
            }
        }
        int candidate = 1;
        while (used.contains(candidate)) {
            candidate++;
        }
        return candidate;
    }

    /**
     * Computes offset ports for every profile that declares a {@code portBase}.
     *
     * @param profiles target service profiles
     * @param slot     allocated slot ({@code >= 1})
     * @return deterministic map of {@code serviceId -> offsetPort}
     */
    public static Map<String, Integer> computePorts(Collection<LaneServiceProfile> profiles, int slot) {
        Map<String, Integer> ports = new LinkedHashMap<>();
        if (profiles == null) {
            return ports;
        }
        for (LaneServiceProfile profile : profiles) {
            Integer port = profile.computePort(slot);
            if (port != null) {
                ports.put(profile.getServiceId(), port);
            }
        }
        return ports;
    }

    /**
     * Detects enabled services sharing the same {@code portBase % 10} digit, which risks
     * overlapping offsets as slots advance by {@value LaneWorkspace#SLOT_PORT_STRIDE}.
     *
     * @param profiles service profiles to inspect
     * @return warning messages (empty when no collisions exist)
     */
    public static List<String> detectPortBaseModuloCollisions(Collection<LaneServiceProfile> profiles) {
        if (profiles == null || profiles.isEmpty()) {
            return List.of();
        }
        Map<Integer, List<String>> byMod = new TreeMap<>();
        for (LaneServiceProfile profile : profiles) {
            if (!profile.isEnabled() || profile.getPortBase() == null) {
                continue;
            }
            int mod = Math.floorMod(profile.getPortBase(), LaneWorkspace.SLOT_PORT_STRIDE);
            byMod.computeIfAbsent(mod, ignored -> new ArrayList<>()).add(profile.getServiceId());
        }
        List<String> warnings = new ArrayList<>();
        for (Map.Entry<Integer, List<String>> entry : byMod.entrySet()) {
            if (entry.getValue().size() > 1) {
                warnings.add("portBase modulo 10 collision (" + entry.getKey() + "): "
                        + String.join(", ", entry.getValue()));
            }
        }
        return warnings;
    }

    /**
     * Finds template keys referencing {@code {port:<serviceId>}} for services without a configured port.
     *
     * @param profiles service profiles to inspect
     * @return warning messages for unresolved port references
     */
    public static List<String> detectMissingPortReferences(Collection<LaneServiceProfile> profiles) {
        if (profiles == null || profiles.isEmpty()) {
            return List.of();
        }
        Set<String> portBearingIds = new HashSet<>();
        for (LaneServiceProfile profile : profiles) {
            if (profile.getPortBase() != null) {
                portBearingIds.add(profile.getServiceId());
            }
        }
        List<String> warnings = new ArrayList<>();
        for (LaneServiceProfile profile : profiles) {
            checkTemplateMap(profile.getServiceId(), profile.getEnvTemplates(), portBearingIds, warnings);
            checkTemplateMap(profile.getServiceId(), profile.getShellEnvTemplates(), portBearingIds, warnings);
        }
        return warnings;
    }

    private static void checkTemplateMap(String serviceId,
                                         Map<String, String> templates,
                                         Set<String> portBearingIds,
                                         List<String> warnings) {
        for (Map.Entry<String, String> entry : templates.entrySet()) {
            Matcher matcher = PORT_REF_PATTERN.matcher(entry.getValue());
            while (matcher.find()) {
                String refId = matcher.group(1).trim();
                if (!refId.isEmpty() && !portBearingIds.contains(refId)) {
                    warnings.add("Service " + serviceId + " key " + entry.getKey()
                            + " references missing port service: " + refId);
                }
            }
        }
    }
}
