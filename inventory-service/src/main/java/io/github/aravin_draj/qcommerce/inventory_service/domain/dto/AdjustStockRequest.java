package io.github.aravin_draj.qcommerce.inventory_service.domain.dto;

import io.github.aravin_draj.qcommerce.inventory_service.domain.LedgerReason;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record AdjustStockRequest(
        @NotBlank(message = "storeId is required")
        @Size(max = 36, message = "storeId must be at most 36 characters")
        String storeId,

        @NotBlank(message = "skuId is required")
        @Size(max = 50, message = "skuId must be at most 50 characters")
        String skuId,

        @NotNull(message = "quantity is required")
        @Min(value = 1, message = "Adjustment quantity must be at least 1")
        Integer quantity,

        @NotNull(message = "reason is required")
        LedgerReason reason,

        @NotBlank(message = "actorId is required")
        @Size(max = 50, message = "actorId must be at most 50 characters")
        String actorId,

        @Size(max = 100, message = "referenceId must be at most 100 characters")
        String referenceId
) {
}
