package com.example.agentweb.app.orchestration;

/**
 * 宿主机并发子进程配额已满异常。
 *
 * @author zhourui
 * @since 2026-12-19
 */
public class OrchestrationCapacityExceededException extends RuntimeException {

    private final int maxCapacity;

    /**
     * 构造并发容量超限异常。
     *
     * @param maxCapacity 允许的最大并发子进程数
     */
    public OrchestrationCapacityExceededException(int maxCapacity) {
        super("Concurrent sub-process capacity exceeded (max=" + maxCapacity + ")");
        this.maxCapacity = maxCapacity;
    }

    /**
     * 返回允许的最大并发子进程数。
     *
     * @return 最大并发槽位数
     */
    public int getMaxCapacity() {
        return maxCapacity;
    }
}
