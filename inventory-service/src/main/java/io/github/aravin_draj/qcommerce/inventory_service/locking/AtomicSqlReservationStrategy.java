package io.github.aravin_draj.qcommerce.inventory_service.locking;

import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreInventoryId;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationItemRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationRequest;
import io.github.aravin_draj.qcommerce.inventory_service.exception.InsufficientStockException;
import io.github.aravin_draj.qcommerce.inventory_service.repository.StoreInventoryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * Concurrency-safe reservation strategy backed by a single conditional SQL UPDATE.
 * PostgreSQL locks the target row during UPDATE and re-evaluates available_qty >= quantity
 * against the latest committed value, preventing lost updates and overselling.
 */
@Slf4j
@Component("atomicSqlReservationStrategy")
@RequiredArgsConstructor
public class AtomicSqlReservationStrategy implements ReservationStrategy {

    private static final String STRATEGY_NAME = "ATOMIC_SQL";

    private final StoreInventoryRepository storeInventoryRepository;

    @Override
    @Transactional
    public ReservationResult reserve(ReservationRequest request) {
        String storeId = request.storeId().trim();

        // Sort by skuId ascending so concurrent multi-SKU carts lock DB rows in a consistent order
        List<ReservationItemRequest> sortedItems = request.items().stream()
                .sorted(Comparator.comparing(item -> item.skuId().trim()))
                .toList();

        for (ReservationItemRequest item : sortedItems) {
            String skuId = item.skuId().trim();
            int requestedQty = item.quantity();

            int updatedRows = storeInventoryRepository.reserveStockAtomically(storeId, skuId, requestedQty);

            if (updatedRows == 0) {
                StoreInventoryId inventoryId = new StoreInventoryId(storeId, skuId);
                if (!storeInventoryRepository.existsById(inventoryId)) {
                    throw new NoSuchElementException(
                            "SKU not found in store: storeId=" + storeId + ", skuId=" + skuId);
                }
                throw new InsufficientStockException(
                        "Insufficient available stock for storeId=" + storeId
                                + ", skuId=" + skuId
                                + ", requested=" + requestedQty);
            }

            log.debug("[ATOMIC_SQL] Reserved storeId={}, skuId={}, qty={}", storeId, skuId, requestedQty);
        }

        return ReservationResult.of(STRATEGY_NAME);
    }
}