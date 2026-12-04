package io.github.aravin_draj.qcommerce.inventory_service.domain.dto;

import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreInventory;

import java.time.Instant;

public record InventoryResponse(
        String storeId,
        String skuId,
        String skuName,
        Integer availableQty,
        Integer reservedQty,
        Instant updatedAt
) {
    public static InventoryResponse from(StoreInventory inventory) {
        return new InventoryResponse(
                inventory.getId().getStoreId(),
                inventory.getId().getSkuId(),
                inventory.getSkuName(),
                inventory.getAvailableQty(),
                inventory.getReservedQty(),
                inventory.getUpdatedAt()
        );
    }
}