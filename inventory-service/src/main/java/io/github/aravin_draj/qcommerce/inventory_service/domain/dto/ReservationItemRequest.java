package io.github.aravin_draj.qcommerce.inventory_service.domain.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ReservationItemRequest(
        @NotBlank(message = "skuId is required")
        @Size(max = 50, message = "skuId must be at most 50 characters")
        String skuId,

        @NotNull(message = "quantity is required")
        @Min(value = 1, message = "Reservation quantity must be at least 1")
        Integer quantity
) {
}