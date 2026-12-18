package io.github.aravin_draj.qcommerce.inventory_service.config;

import io.github.aravin_draj.qcommerce.inventory_service.locking.*;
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
            AtomicSqlReservationStrategy atomicSqlReservationStrategy,
            DbOptimisticReservationStrategy dbOptimisticReservationStrategy,
            RedissonReservationStrategy redissonReservationStrategy
    ) {
        LockingStrategyType strategyType = properties.getStrategy();

        ReservationStrategy selected = switch (strategyType) {
            case NONE -> naiveReservationStrategy;
            case ATOMIC_SQL -> atomicSqlReservationStrategy;
            case DB_OPTIMISTIC -> dbOptimisticReservationStrategy;
            case REDISSON_LOCK -> redissonReservationStrategy;
        };

        log.info("Active inventory locking strategy configured: {}", strategyType);
        return request -> selected.reserve(request);
    }
}