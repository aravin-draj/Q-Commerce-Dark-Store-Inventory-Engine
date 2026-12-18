package io.github.aravin_draj.qcommerce.inventory_service.locking;

import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreInventory;
import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreInventoryId;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationItemRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationRequest;
import io.github.aravin_draj.qcommerce.inventory_service.exception.InsufficientStockException;
import io.github.aravin_draj.qcommerce.inventory_service.repository.StoreInventoryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Optimistic-locking reservation strategy backed by JPA @Version on StoreInventory.
 * Reads current row + version, checks availability, and flushes an UPDATE ... WHERE version = ?.
 * On concurrent modification, Hibernate throws OptimisticLockingFailureException, which
 * triggers a full transaction rollback and bounded retry in ReservationService.
 */
@Slf4j
@Component("dbOptimisticReservationStrategy")
@RequiredArgsConstructor
public class DbOptimisticReservationStrategy implements ReservationStrategy {

    private static final String STRATEGY_NAME = "DB_OPTIMISTIC";

    private final StoreInventoryRepository storeInventoryRepository;

    private final AtomicLong totalRetryCount = new AtomicLong(0);
    private final AtomicLong exhaustedRetryCount = new AtomicLong(0);

    @Override
    public ReservationResult reserve(ReservationRequest request) {
        String storeId = request.storeId().trim();

        List<ReservationItemRequest> sortedItems = request.items().stream()
                .sorted(Comparator.comparing(item -> item.skuId().trim()))
                .toList();

        for (ReservationItemRequest item : sortedItems) {
            String skuId = item.skuId().trim();
            int requestedQty = item.quantity();

            StoreInventory inventory = storeInventoryRepository.findById(new StoreInventoryId(storeId, skuId))
                    .orElseThrow(() -> new NoSuchElementException(
                            "SKU not found in store: storeId=" + storeId + ", skuId=" + skuId));

            if (inventory.getAvailableQty() < requestedQty) {
                throw new InsufficientStockException(
                        "Insufficient available stock for storeId=" + storeId
                                + ", skuId=" + skuId
                                + ", requested=" + requestedQty);
            }

            inventory.setAvailableQty(inventory.getAvailableQty() - requestedQty);
            inventory.setReservedQty(inventory.getReservedQty() + requestedQty);

            // saveAndFlush forces UPDATE ... WHERE version = ? immediately so
            // OptimisticLockingFailureException fires inside the active transaction
            storeInventoryRepository.saveAndFlush(inventory);

            log.debug("[DB_OPTIMISTIC] Reserved storeId={}, skuId={}, qty={}, version={}",
                    storeId, skuId, requestedQty, inventory.getVersion());
        }

        return ReservationResult.of(STRATEGY_NAME);
    }

    public void recordRetry() {
        totalRetryCount.incrementAndGet();
    }

    public void recordExhausted() {
        exhaustedRetryCount.incrementAndGet();
    }

    public long getTotalRetryCount() {
        return totalRetryCount.get();
    }

    public long getExhaustedRetryCount() {
        return exhaustedRetryCount.get();
    }

    public void resetMetrics() {
        totalRetryCount.set(0);
        exhaustedRetryCount.set(0);
    }
}
