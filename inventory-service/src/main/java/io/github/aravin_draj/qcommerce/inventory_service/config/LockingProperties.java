package io.github.aravin_draj.qcommerce.inventory_service.config;

import io.github.aravin_draj.qcommerce.inventory_service.locking.LockingStrategyType;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Getter
@Setter
@Validated
@ConfigurationProperties(prefix = "inventory.locking")
public class LockingProperties {

    @NotNull(message = "inventory.locking.strategy must not be null")
    private LockingStrategyType strategy = LockingStrategyType.NONE;

    @Min(value = 1, message = "inventory.locking.wait-timeout-ms must be >= 1")
    private long waitTimeoutMs = 5000L;

    @Min(value = 0, message = "inventory.locking.max-optimistic-retries must be >= 0")
    private int maxOptimisticRetries = 10;
}