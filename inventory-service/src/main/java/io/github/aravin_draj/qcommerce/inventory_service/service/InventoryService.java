package io.github.aravin_draj.qcommerce.inventory_service.service;

import io.github.aravin_draj.qcommerce.inventory_service.domain.InventoryLedger;
import io.github.aravin_draj.qcommerce.inventory_service.domain.LedgerReason;
import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreInventory;
import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreInventoryId;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.AdjustStockRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.InventoryResponse;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.RestockRequest;
import io.github.aravin_draj.qcommerce.inventory_service.repository.DarkStoreRepository;
import io.github.aravin_draj.qcommerce.inventory_service.repository.InventoryLedgerRepository;
import io.github.aravin_draj.qcommerce.inventory_service.repository.StoreInventoryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.NoSuchElementException;

@Slf4j
@Service
@RequiredArgsConstructor
public class InventoryService {

    private final DarkStoreRepository darkStoreRepository;
    private final StoreInventoryRepository storeInventoryRepository;
    private final InventoryLedgerRepository inventoryLedgerRepository;

    @Transactional
    public InventoryResponse restock(RestockRequest request) {
        validateRestockRequest(request);

        String storeId = request.storeId().trim();
        String skuId = request.skuId().trim();
        String skuName = request.skuName().trim();
        String actorId = request.actorId().trim();
        String referenceId = normalizeOptional(request.referenceId());

        ensureStoreExists(storeId);

        StoreInventoryId inventoryId = new StoreInventoryId(storeId, skuId);

        StoreInventory inventory = storeInventoryRepository.findById(inventoryId)
                .map(existing -> {
                    existing.setAvailableQty(existing.getAvailableQty() + request.quantity());
                    existing.setSkuName(skuName);
                    return existing;
                })
                .orElseGet(() -> StoreInventory.builder()
                        .id(inventoryId)
                        .skuName(skuName)
                        .availableQty(request.quantity())
                        .reservedQty(0)
                        .build());

        StoreInventory savedInventory = storeInventoryRepository.save(inventory);

        recordLedger(storeId, skuId, request.quantity(), LedgerReason.RESTOCK, actorId, referenceId);

        log.info("Restocked storeId={}, skuId={}, qty={}, newAvailable={}",
                storeId, skuId, request.quantity(), savedInventory.getAvailableQty());

        return InventoryResponse.from(savedInventory);
    }

    @Transactional
    public InventoryResponse adjust(AdjustStockRequest request) {
        validateAdjustRequest(request);

        String storeId = request.storeId().trim();
        String skuId = request.skuId().trim();
        String actorId = request.actorId().trim();
        String referenceId = normalizeOptional(request.referenceId());

        ensureStoreExists(storeId);

        StoreInventoryId inventoryId = new StoreInventoryId(storeId, skuId);
        StoreInventory inventory = storeInventoryRepository.findById(inventoryId)
                .orElseThrow(() -> new NoSuchElementException(
                        "SKU not found in store: storeId=" + storeId + ", skuId=" + skuId));

        if (inventory.getAvailableQty() < request.quantity()) {
            throw new IllegalStateException(
                    "Insufficient available stock to adjust: available=" + inventory.getAvailableQty()
                            + ", requestedAdjustment=" + request.quantity());
        }

        inventory.setAvailableQty(inventory.getAvailableQty() - request.quantity());
        StoreInventory savedInventory = storeInventoryRepository.save(inventory);

        recordLedger(storeId, skuId, -request.quantity(), request.reason(), actorId, referenceId);

        log.info("Adjusted storeId={}, skuId={}, delta={}, reason={}, newAvailable={}",
                storeId, skuId, -request.quantity(), request.reason(), savedInventory.getAvailableQty());

        return InventoryResponse.from(savedInventory);
    }

    private void ensureStoreExists(String storeId) {
        if (!darkStoreRepository.existsById(storeId)) {
            throw new NoSuchElementException("Dark store not found: " + storeId);
        }
    }

    private void recordLedger(
            String storeId,
            String skuId,
            int delta,
            LedgerReason reason,
            String actorId,
            String referenceId
    ) {
        InventoryLedger ledgerEntry = InventoryLedger.builder()
                .storeId(storeId)
                .skuId(skuId)
                .delta(delta)
                .reason(reason)
                .actorId(actorId)
                .referenceId(referenceId)
                .build();
        inventoryLedgerRepository.save(ledgerEntry);
    }

    private String normalizeOptional(String value) {
        return (value != null && !value.isBlank()) ? value.trim() : null;
    }

    private void validateRestockRequest(RestockRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Restock request must not be null");
        }
        if (request.storeId() == null || request.storeId().isBlank()) {
            throw new IllegalArgumentException("storeId must not be blank");
        }
        if (request.skuId() == null || request.skuId().isBlank()) {
            throw new IllegalArgumentException("skuId must not be blank");
        }
        if (request.skuName() == null || request.skuName().isBlank()) {
            throw new IllegalArgumentException("skuName must not be blank");
        }
        if (request.quantity() == null || request.quantity() <= 0) {
            throw new IllegalArgumentException("Restock quantity must be > 0");
        }
        if (request.actorId() == null || request.actorId().isBlank()) {
            throw new IllegalArgumentException("actorId must not be blank");
        }
    }

    private void validateAdjustRequest(AdjustStockRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Adjust request must not be null");
        }
        if (request.storeId() == null || request.storeId().isBlank()) {
            throw new IllegalArgumentException("storeId must not be blank");
        }
        if (request.skuId() == null || request.skuId().isBlank()) {
            throw new IllegalArgumentException("skuId must not be blank");
        }
        if (request.quantity() == null || request.quantity() <= 0) {
            throw new IllegalArgumentException("Adjustment quantity must be > 0");
        }
        if (request.reason() != LedgerReason.DAMAGE && request.reason() != LedgerReason.SHRINKAGE) {
            throw new IllegalArgumentException("Adjustment reason must be DAMAGE or SHRINKAGE");
        }
        if (request.actorId() == null || request.actorId().isBlank()) {
            throw new IllegalArgumentException("actorId must not be blank");
        }
    }
}
