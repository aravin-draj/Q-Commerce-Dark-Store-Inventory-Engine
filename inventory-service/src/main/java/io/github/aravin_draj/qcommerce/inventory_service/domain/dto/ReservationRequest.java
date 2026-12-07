package io.github.aravin_draj.qcommerce.inventory_service.domain.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

public record ReservationRequest(
        @NotBlank(message = "storeId is required")
        @Size(max = 36, message = "storeId must be at most 36 characters")
        String storeId,

        @NotBlank(message = "customerId is required")
        @Size(max = 50, message = "customerId must be at most 50 characters")
        String customerId,

        @NotEmpty(message = "At least one item is required for reservation")
        List<@Valid ReservationItemRequest> items
) {
}