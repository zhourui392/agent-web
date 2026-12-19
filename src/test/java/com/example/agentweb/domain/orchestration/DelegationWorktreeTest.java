package com.example.agentweb.domain.orchestration;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link DelegationWorktree}, {@link DelegationRepoWorktree},
 * and {@link DelegationMergeStrategy}.
 *
 * @author zhourui
 * @since 2026-12-19
 */
class DelegationWorktreeTest {

    private static final String BASE_OID = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String HEAD_OID = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    private static final int FILES_A = 2;
    private static final int INSERTIONS_A = 10;
    private static final int DELETIONS_A = 3;
    private static final int FILES_B = 1;
    private static final int INSERTIONS_B = 4;
    private static final int DELETIONS_B = 1;

    @Test
    void jsonRoundTripPreservesAllFieldsAndAggregates() throws Exception {
        String ref = DelegationWorktreeNamespace.buildPrivateRef("alice", "r1", "d1");
        DelegationRepoWorktree repoA = DelegationRepoWorktree.builder()
                .repoRelPath("repo-a")
                .baseCommit(BASE_OID)
                .worktreePath("/tmp/wt/repo-a")
                .privateRef(ref)
                .headCommit(HEAD_OID)
                .changedFilesCount(FILES_A)
                .insertions(INSERTIONS_A)
                .deletions(DELETIONS_A)
                .diffStat("2 files changed")
                .hasChanges(true)
                .dirtyBaselineApplied(true)
                .build();
        DelegationRepoWorktree repoB = DelegationRepoWorktree.builder()
                .repoRelPath("services/repo-b")
                .baseCommit(BASE_OID)
                .worktreePath("/tmp/wt/services/repo-b")
                .privateRef(ref)
                .changedFilesCount(FILES_B)
                .insertions(INSERTIONS_B)
                .deletions(DELETIONS_B)
                .hasChanges(true)
                .build();
        DelegationWorktree worktree = DelegationWorktree.builder()
                .worktreeRoot("/tmp/wt")
                .repos(List.of(repoA, repoB))
                .integrationStatus(DelegationIntegrationStatus.UNMERGED)
                .cleanupStatus(DelegationCleanupStatus.ACTIVE)
                .build();

        ObjectMapper mapper = new ObjectMapper();
        String json = mapper.writeValueAsString(worktree);
        DelegationWorktree restored = mapper.readValue(json, DelegationWorktree.class);

        assertEquals(worktree, restored);
        assertEquals(FILES_A + FILES_B, restored.totalChangedFiles());
        assertEquals(INSERTIONS_A + INSERTIONS_B, restored.totalInsertions());
        assertEquals(DELETIONS_A + DELETIONS_B, restored.totalDeletions());
        assertTrue(restored.hasAnyChanges());
        assertTrue(restored.findRepo("services/repo-b").isPresent());
        restored.validateAllRemovable("alice");
        assertThrows(IllegalStateException.class, () -> restored.validateAllRemovable("bob"));
    }

    @Test
    void rejectsInvalidRefsDuplicatePathsAndTraversalSegments() {
        String validRef = DelegationWorktreeNamespace.buildPrivateRef("alice", "r1", "d1");

        assertThrows(IllegalArgumentException.class, () -> DelegationRepoWorktree.builder()
                .repoRelPath(".")
                .baseCommit(BASE_OID)
                .worktreePath("/tmp/wt")
                .privateRef("feature/not-allowed")
                .build());
        assertThrows(IllegalArgumentException.class, () -> DelegationRepoWorktree.builder()
                .repoRelPath("../escape")
                .baseCommit(BASE_OID)
                .worktreePath("/tmp/wt")
                .privateRef(validRef)
                .build());
        DelegationRepoWorktree single = DelegationRepoWorktree.builder()
                .repoRelPath(".")
                .baseCommit(BASE_OID)
                .worktreePath("/tmp/wt")
                .privateRef(validRef)
                .build();
        assertThrows(IllegalArgumentException.class, () -> DelegationWorktree.builder()
                .worktreeRoot("/tmp/wt")
                .repos(List.of(single, single))
                .build());
    }

    @Test
    void parseOrDefaultHandlesBlankCaseInsensitivityAndInvalidValues() {
        assertEquals(DelegationMergeStrategy.MERGE_NO_FF, DelegationMergeStrategy.parseOrDefault(null));
        assertEquals(DelegationMergeStrategy.MERGE_NO_FF, DelegationMergeStrategy.parseOrDefault("  "));
        assertEquals(DelegationMergeStrategy.SQUASH_COMMIT,
                DelegationMergeStrategy.parseOrDefault("squash_commit"));
        assertThrows(IllegalArgumentException.class,
                () -> DelegationMergeStrategy.parseOrDefault("rebase"));
    }
}
