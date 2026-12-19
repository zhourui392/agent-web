package com.example.agentweb.app.orchestration;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@link OrchestrationCapacityGuard} 并发槽位与幂等释放单元测试。
 *
 * @author zhourui
 * @since 2026-12-19
 */
class OrchestrationCapacityGuardTest {

    @Test
    void rejectsBeyondMaxCapacityAndReleasesIdempotently() {
        OrchestrationCapacityGuard guard = new OrchestrationCapacityGuard(2);

        OrchestrationCapacityGuard.Lease first = guard.tryAcquire();
        OrchestrationCapacityGuard.Lease second = guard.tryAcquire();
        assertEquals(2, guard.activeCount());
        assertEquals(0, guard.availablePermits());

        OrchestrationCapacityExceededException ex = assertThrows(
                OrchestrationCapacityExceededException.class, guard::tryAcquire);
        assertEquals(2, ex.getMaxCapacity());

        first.close();
        first.close();
        assertEquals(1, guard.activeCount());
        assertEquals(1, guard.availablePermits());

        try (OrchestrationCapacityGuard.Lease third = guard.tryAcquire()) {
            assertEquals(2, guard.activeCount());
        }
        assertEquals(1, guard.activeCount());

        second.close();
        assertEquals(0, guard.activeCount());
        assertEquals(2, guard.availablePermits());
    }

    @Test
    void rejectsNonPositiveCapacity() {
        assertThrows(IllegalArgumentException.class, () -> new OrchestrationCapacityGuard(0));
        assertThrows(IllegalArgumentException.class, () -> new OrchestrationCapacityGuard(-3));
    }
}
