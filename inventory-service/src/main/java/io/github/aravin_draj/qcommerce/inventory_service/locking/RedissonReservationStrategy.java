package io.github.aravin_draj.qcommerce.inventory_service.locking;

import io.github.aravin_draj.qcommerce.inventory_service.config.LockingProperties;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationRequest;
import io.github.aravin_draj.qcommerce.inventory_service.exception.LockAcquisitionException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Two-layer concurrency reservation strategy:
 * Layer 1: Redisson distributed lock scoped per (storeId, skuId) across JVMs.
 *          Multi-SKU carts sort skuIds ascending and acquire a RedissonMultiLock
 *          to prevent deadlocks and livelocks.
 * Layer 2: Atomic conditional SQL UPDATE inside PostgreSQL as the hard safety net.
 */
@Slf4j
@Component("redissonReservationStrategy")
@RequiredArgsConstructor
public class RedissonReservationStrategy implements ReservationStrategy {

    private static final String STRATEGY_NAME = "REDISSON_LOCK";
    private static final String LOCK_KEY_FORMAT = "lock:store:%s:sku:%s";

    private final RedissonClient redissonClient;
    private final AtomicSqlReservationStrategy atomicSqlReservationStrategy;
    private final LockingProperties lockingProperties;

    @Override
    public ReservationResult reserve(ReservationRequest request) {
        if (request.items() == null || request.items().isEmpty()) {
            throw new IllegalArgumentException("At least one item is required for reservation");
        }

        String storeId = request.storeId().trim();

        // Sort distinct skuIds ascending so overlapping carts never deadlock or livelock
        List<String> sortedLockKeys = request.items().stream()
                .map(item -> item.skuId().trim())
                .distinct()
                .sorted()
                .map(skuId -> String.format(LOCK_KEY_FORMAT, storeId, skuId))
                .toList();

        RLock[] sortedLocks = sortedLockKeys.stream()
                .map(redissonClient::getLock)
                .toArray(RLock[]::new);

        RLock lock = (sortedLocks.length == 1)
                ? sortedLocks[0]
                : redissonClient.getMultiLock(sortedLocks);

        long waitTimeoutMs = lockingProperties.getWaitTimeoutMs();
        boolean acquired = false;
        try {
            // 2-arg tryLock omits leaseTime so Redisson's Watchdog stays active
            acquired = lock.tryLock(waitTimeoutMs, TimeUnit.MILLISECONDS);
            if (!acquired) {
                throw new LockAcquisitionException(
                        "Could not acquire inventory lock(s) within " + waitTimeoutMs + " ms for keys=" + sortedLockKeys);
            }

            log.debug("[REDISSON_LOCK] Acquired lockKeys={}", sortedLockKeys);
            atomicSqlReservationStrategy.reserve(request);
            return ReservationResult.of(STRATEGY_NAME);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new LockAcquisitionException("Interrupted while waiting for inventory lock(s): " + sortedLockKeys, ex);
        } finally {
            if (acquired && lock.isHeldByCurrentThread()) {
                lock.unlock();
                log.debug("[REDISSON_LOCK] Released lockKeys={}", sortedLockKeys);
            }
        }
    }
}