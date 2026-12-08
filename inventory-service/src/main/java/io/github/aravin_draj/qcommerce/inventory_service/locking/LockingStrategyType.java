package io.github.aravin_draj.qcommerce.inventory_service.locking;

public enum LockingStrategyType {
    NONE,
    ATOMIC_SQL,
    DB_OPTIMISTIC,
    REDISSON_LOCK
}