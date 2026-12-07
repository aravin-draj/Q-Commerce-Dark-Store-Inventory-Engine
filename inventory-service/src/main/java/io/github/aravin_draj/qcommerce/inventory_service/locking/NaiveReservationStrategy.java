package io.github.aravin_draj.qcommerce.inventory_service.locking;

import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreInventory;
import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreInventoryId;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationItemRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationRequest;
import io.github.aravin_draj.qcommerce.inventory_service.repository.StoreInventoryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.NoSuchElementException;

/**
 * INTENTIONALLY BUGGY (NON-ATOMIC) RESERVATION STRATEGY — FOR CONCURRENCY DEMONSTRATION ONLY.
 * Do NOT use this strategy in production. Kept solely to reproduce the overselling failure
 * under load and benchmark against AtomicSql, DbOptimistic, and Redisson strategies.
 */
@Slf4j
@Component("naiveReservationStrategy")
@RequiredArgsConstructor
public class NaiveReservationStrategy implements ReservationStrategy {

    private static final String STRATEGY_NAME = "NONE";

    private final StoreInventoryRepository storeInventoryRepository;

    @Override
    @Transactional
    public ReservationResult reserve(ReservationRequest request) {
        String storeId = request.storeId().trim();

        for (ReservationItemRequest item : request.items()) {
            String skuId = item.skuId().trim();
            int requestedQty = item.quantity();

            StoreInventoryId inventoryId = new StoreInventoryId(storeId, skuId);

            // 1. Plain SELECT with no row lock — concurrent transactions read the same snapshot!
            StoreInventory inventory = storeInventoryRepository.findById(inventoryId)
                    .orElseThrow(() -> new NoSuchElementException(
                            "SKU not found in store: storeId=" + storeId + ", skuId=" + skuId));

            // 2. Check availability in Java memory (stale as soon as another thread commits or reads)
            if (inventory.getAvailableQty() < requestedQty) {
                throw new IllegalStateException(
                        "Insufficient available stock for skuId=" + skuId
                                + ": available=" + inventory.getAvailableQty()
                                + ", requested=" + requestedQty);
            }

            // 3. Modify in Java memory and save (non-atomic overwrite; lost-update race window!)
            inventory.setAvailableQty(inventory.getAvailableQty() - requestedQty);
            inventory.setReservedQty(inventory.getReservedQty() + requestedQty);
            storeInventoryRepository.save(inventory);

            log.debug("[NAIVE] Reserved storeId={}, skuId={}, qty={}, newAvailable={}, newReserved={}",
                    storeId, skuId, requestedQty,
                    inventory.getAvailableQty(), inventory.getReservedQty());
        }

        return new ReservationResult(STRATEGY_NAME, 0);
    }
}