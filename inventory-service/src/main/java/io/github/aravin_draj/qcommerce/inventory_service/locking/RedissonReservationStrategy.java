package io.github.aravin_draj.qcommerce.inventory_service.locking;

import io.github.aravin_draj.qcommerce.inventory_service.config.LockingProperties;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationItemRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationRequest;
import io.github.aravin_draj.qcommerce.inventory_service.exception.LockAcquisitionException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * Two-layer concurrency reservation strategy:
 * Layer 1: Redisson distributed lock scoped per (storeId, skuId) across JVMs.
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
        if (request.items().size() != 1) {
            throw new IllegalArgumentException(
                    "Single-SKU Redisson strategy supports 1 item per request (multi-SKU ordering comes in Step 60)");
        }

        String storeId = request.storeId().trim();
        ReservationItemRequest item = request.items().getFirst();
        String skuId = item.skuId().trim();
        String lockKey = String.format(LOCK_KEY_FORMAT, storeId, skuId);
        long waitTimeoutMs = lockingProperties.getWaitTimeoutMs();

        RLock lock = redissonClient.getLock(lockKey);
        boolean acquired = false;
        try {
            // 2-arg tryLock omits leaseTime so Redisson's Watchdog (30s TTL, renewed every 10s) stays active
            acquired = lock.tryLock(waitTimeoutMs, TimeUnit.MILLISECONDS);
            if (!acquired) {
                throw new LockAcquisitionException(
                        "Could not acquire inventory lock within " + waitTimeoutMs + " ms for key=" + lockKey);
            }

            log.debug("[REDISSON_LOCK] Acquired lockKey={}", lockKey);
            atomicSqlReservationStrategy.reserve(request);
            return ReservationResult.of(STRATEGY_NAME);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new LockAcquisitionException("Interrupted while waiting for inventory lock: " + lockKey, ex);
        } finally {
            if (acquired && lock.isHeldByCurrentThread()) {
                lock.unlock();
                log.debug("[REDISSON_LOCK] Released lockKey={}", lockKey);
            }
        }
    }
}