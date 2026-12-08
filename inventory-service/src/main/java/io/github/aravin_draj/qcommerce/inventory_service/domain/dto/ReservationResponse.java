package io.github.aravin_draj.qcommerce.inventory_service.domain.dto;

import io.github.aravin_draj.qcommerce.inventory_service.domain.InventoryReservation;
import io.github.aravin_draj.qcommerce.inventory_service.domain.InventoryReservationItem;
import io.github.aravin_draj.qcommerce.inventory_service.domain.ReservationStatus;
import io.github.aravin_draj.qcommerce.inventory_service.locking.ReservationResult;

import java.time.Instant;
import java.util.List;

public record ReservationResponse(
        String reservationId,
        String storeId,
        String customerId,
        String idempotencyKey,
        ReservationStatus status,
        Instant expiresAt,
        Instant createdAt,
        String strategyUsed,
        int retryAttempts,
        List<ItemSummary> items
) {
    public record ItemSummary(
            String skuId,
            Integer quantity
    ) {
        public static ItemSummary from(InventoryReservationItem item) {
            return new ItemSummary(item.getSkuId(), item.getQuantity());
        }
    }

    public static ReservationResponse from(InventoryReservation reservation, ReservationResult result) {
        List<ItemSummary> itemSummaries = reservation.getItems()
                .stream()
                .map(ItemSummary::from)
                .toList();

        return new ReservationResponse(
                reservation.getReservationId(),
                reservation.getStoreId(),
                reservation.getCustomerId(),
                reservation.getIdempotencyKey(),
                reservation.getStatus(),
                reservation.getExpiresAt(),
                reservation.getCreatedAt(),
                result.strategyUsed(),
                result.retryAttempts(),
                itemSummaries
        );
    }
}