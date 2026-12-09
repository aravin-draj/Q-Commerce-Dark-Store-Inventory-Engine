package io.github.aravin_draj.qcommerce.inventory_service.config;

import io.github.aravin_draj.qcommerce.inventory_service.locking.AtomicSqlReservationStrategy;
import io.github.aravin_draj.qcommerce.inventory_service.locking.LockingStrategyType;
import io.github.aravin_draj.qcommerce.inventory_service.locking.NaiveReservationStrategy;
import io.github.aravin_draj.qcommerce.inventory_service.locking.ReservationStrategy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

@Slf4j
@Configuration
@EnableConfigurationProperties(LockingProperties.class)
public class LockingStrategyConfig {

    @Bean
    @Primary
    public ReservationStrategy activeReservationStrategy(
            LockingProperties properties,
            NaiveReservationStrategy naiveReservationStrategy,
            AtomicSqlReservationStrategy atomicSqlReservationStrategy
    ) {
        LockingStrategyType strategyType = properties.getStrategy();

        ReservationStrategy selected = switch (strategyType) {
            case NONE -> naiveReservationStrategy;
            case ATOMIC_SQL -> atomicSqlReservationStrategy;
            case DB_OPTIMISTIC, REDISSON_LOCK -> throw new IllegalStateException(
                    "Locking strategy " + strategyType + " is not implemented yet");
        };

        log.info("Active inventory locking strategy configured: {}", strategyType);
        return request -> selected.reserve(request);
    }
}