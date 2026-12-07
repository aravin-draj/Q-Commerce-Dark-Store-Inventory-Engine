package io.github.aravin_draj.qcommerce.inventory_service.locking;

import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationRequest;

/**
 * Strategy contract for reserving inventory stock under concurrency.
 * Implementations define how stock rows in store_inventory are locked and decremented
 * (e.g., NONE/naive JPA, ATOMIC_SQL, DB_OPTIMISTIC, or REDISSON_LOCK).
 */
public interface ReservationStrategy {

    ReservationResult reserve(ReservationRequest request);
}