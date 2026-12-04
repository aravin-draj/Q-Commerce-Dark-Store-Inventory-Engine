package io.github.aravin_draj.qcommerce.inventory_service.domain.dto;

import io.github.aravin_draj.qcommerce.inventory_service.domain.DarkStore;
import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreStatus;

import java.math.BigDecimal;
import java.time.Instant;

public record StoreResponse(
        String storeId,
        String name,
        Double latitude,
        Double longitude,
        BigDecimal serviceRadiusKm,
        StoreStatus status,
        Instant createdAt
) {
    public static StoreResponse from(DarkStore store) {
        return new StoreResponse(
                store.getStoreId(),
                store.getName(),
                store.getLatitude(),
                store.getLongitude(),
                store.getServiceRadiusKm(),
                store.getStatus(),
                store.getCreatedAt()
        );
    }
}