package com.example.agentweb.domain.orchestration;

import com.example.agentweb.domain.worktree.UserSlug;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link DelegationWorktreeNamespace}.
 *
 * @author zhourui
 * @since 2026-12-19
 */
class DelegationWorktreeNamespaceTest {

    @Test
    void buildPrivateRefUsesUserSlugAndShortSegments() {
        String userRef = DelegationWorktreeNamespace.buildPrivateRef("alice@example.com", "run-1", "del-2");
        String expectedPrefix = "wt-del/" + UserSlug.slug("alice@example.com") + "/";

        assertEquals(expectedPrefix + "run-1/del-2", userRef);
        assertTrue(DelegationWorktreeNamespace.isDelegationRef(userRef));
        assertEquals(userRef, DelegationWorktreeNamespace.requireRemovableRef(userRef, "alice@example.com"));
    }

    @Test
    void buildPrivateRefUsesLocalBucketWhenUserBlank() {
        String localRef = DelegationWorktreeNamespace.buildPrivateRef("  ", "run-1", "del-2");

        assertEquals("wt-del/" + UserSlug.LOCAL_BUCKET + "/run-1/del-2", localRef);
        assertEquals(localRef, DelegationWorktreeNamespace.requireRemovableRef(localRef, null));
    }

    @Test
    void shortSegmentHashesLongOrUnsafeIdentifiersDeterministically() {
        String longIdA = "12345678-1234-1234-1234-1234567890aa";
        String longIdB = "12345678-1234-1234-1234-1234567890bb";

        String segA1 = DelegationWorktreeNamespace.shortSegment(longIdA, "runId");
        String segA2 = DelegationWorktreeNamespace.shortSegment(longIdA, "runId");
        String segB = DelegationWorktreeNamespace.shortSegment(longIdB, "runId");
        String unsafe = DelegationWorktreeNamespace.shortSegment("..bad/id with space", "delegationId");

        assertEquals(segA1, segA2);
        assertNotEquals(segA1, segB);
        assertFalse(unsafe.contains("/"));
        assertFalse(unsafe.contains(".."));
        assertFalse(unsafe.contains(" "));
    }

    @Test
    void requireRemovableRefRejectsRealBranchesManualWorktreesOtherUsersAndUnsafeRefs() {
        String userSlug = UserSlug.slug("alice");
        String otherRef = DelegationWorktreeNamespace.buildPrivateRef("bob", "run-1", "del-1");

        assertThrows(IllegalStateException.class,
                () -> DelegationWorktreeNamespace.requireRemovableRef("main", "alice"));
        assertThrows(IllegalStateException.class,
                () -> DelegationWorktreeNamespace.requireRemovableRef("master", "alice"));
        assertThrows(IllegalStateException.class,
                () -> DelegationWorktreeNamespace.requireRemovableRef("feature/keep-me", "alice"));
        assertThrows(IllegalStateException.class,
                () -> DelegationWorktreeNamespace.requireRemovableRef("wt/" + userSlug + "/keep-wt", "alice"));
        assertThrows(IllegalStateException.class,
                () -> DelegationWorktreeNamespace.requireRemovableRef(otherRef, "alice"));
        assertThrows(IllegalStateException.class,
                () -> DelegationWorktreeNamespace.requireRemovableRef(
                        "wt-del/" + userSlug + "/../other", "alice"));
        assertThrows(IllegalStateException.class,
                () -> DelegationWorktreeNamespace.requireRemovableRef(
                        "wt-del/" + userSlug + "/a//b", "alice"));
        assertThrows(IllegalStateException.class,
                () -> DelegationWorktreeNamespace.requireRemovableRef(
                        "wt-del/" + userSlug + "/bad.lock", "alice"));
        assertThrows(IllegalStateException.class,
                () -> DelegationWorktreeNamespace.requireRemovableRef(
                        "wt-del/" + userSlug + "/", "alice"));
    }
}
