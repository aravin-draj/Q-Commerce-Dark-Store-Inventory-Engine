package io.github.aravin_draj.qcommerce.inventory_service.domain.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record RegisterStoreRequest(
        @Size(max = 36, message = "storeId must be at most 36 characters")
        String storeId,

        @NotBlank(message = "Store name is required")
        @Size(max = 100, message = "Store name must be at most 100 characters")
        String name,

        @NotNull(message = "Latitude is required")
        @DecimalMin(value = "-90.0", message = "Latitude must be >= -90.0")
        @DecimalMax(value = "90.0", message = "Latitude must be <= 90.0")
        Double latitude,

        @NotNull(message = "Longitude is required")
        @DecimalMin(value = "-180.0", message = "Longitude must be >= -180.0")
        @DecimalMax(value = "180.0", message = "Longitude must be <= 180.0")
        Double longitude,

        @DecimalMin(value = "0.10", message = "Service radius must be at least 0.10 km")
        @DecimalMax(value = "99.99", message = "Service radius must be at most 99.99 km")
        BigDecimal serviceRadiusKm
) {
}