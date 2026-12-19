package com.example.agentweb.app.orchestration;

import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 宿主机级并发子进程容量守卫。
 *
 * <p>与虚拟线程 stdout 监控执行器解耦：监控线程只负责不阻塞地消费管道输出，
 * 真正的进程并发上限由此信号量精确控制，避免监控池排队引发死锁。</p>
 *
 * @author zhourui
 * @since 2026-12-19
 */
public class OrchestrationCapacityGuard {

    private final int maxCapacity;
    private final Semaphore semaphore;

    /**
     * 创建并发容量守卫。
     *
     * @param maxCapacity 允许的最大并发子进程数，必须大于等于 1
     */
    public OrchestrationCapacityGuard(int maxCapacity) {
        if (maxCapacity < 1) {
            throw new IllegalArgumentException("maxCapacity must be at least 1");
        }
        this.maxCapacity = maxCapacity;
        this.semaphore = new Semaphore(maxCapacity, true);
    }

    /**
     * 非阻塞尝试申请一个并发子进程槽位。
     *
     * @return 可幂等释放的槽位租约
     * @throws OrchestrationCapacityExceededException 当并发槽位已满时抛出
     */
    public Lease tryAcquire() {
        if (!semaphore.tryAcquire()) {
            throw new OrchestrationCapacityExceededException(maxCapacity);
        }
        return new Lease(semaphore);
    }

    /**
     * 查询当前剩余可用槽位数。
     *
     * @return 可用槽位数
     */
    public int availablePermits() {
        return semaphore.availablePermits();
    }

    /**
     * 查询配置的最大并发槽位数。
     *
     * @return 最大并发槽位数
     */
    public int maxCapacity() {
        return maxCapacity;
    }

    /**
     * 查询当前已占用的活跃槽位数。
     *
     * @return 活跃槽位数
     */
    public int activeCount() {
        return maxCapacity - semaphore.availablePermits();
    }

    /**
     * 单次并发槽位租约，重复 {@link #close()} 仅释放一次。
     *
     * @author zhourui
     * @since 2026-12-19
     */
    public static final class Lease implements AutoCloseable {

        private final Semaphore semaphore;
        private final AtomicBoolean released = new AtomicBoolean(false);

        private Lease(Semaphore semaphore) {
            this.semaphore = semaphore;
        }

        @Override
        public void close() {
            if (released.compareAndSet(false, true)) {
                semaphore.release();
            }
        }
    }
}
