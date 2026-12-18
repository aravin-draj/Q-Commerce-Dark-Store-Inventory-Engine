package io.github.aravin_draj.qcommerce.inventory_service;

import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreInventory;
import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreInventoryId;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.RegisterStoreRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationItemRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationResponse;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.RestockRequest;
import io.github.aravin_draj.qcommerce.inventory_service.exception.InsufficientStockException;
import io.github.aravin_draj.qcommerce.inventory_service.locking.DbOptimisticReservationStrategy;
import io.github.aravin_draj.qcommerce.inventory_service.repository.DarkStoreRepository;
import io.github.aravin_draj.qcommerce.inventory_service.repository.InventoryLedgerRepository;
import io.github.aravin_draj.qcommerce.inventory_service.repository.InventoryReservationRepository;
import io.github.aravin_draj.qcommerce.inventory_service.repository.StoreInventoryRepository;
import io.github.aravin_draj.qcommerce.inventory_service.service.InventoryService;
import io.github.aravin_draj.qcommerce.inventory_service.service.ReservationService;
import io.github.aravin_draj.qcommerce.inventory_service.service.StoreService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@TestPropertySource(properties = {
        "inventory.locking.strategy=DB_OPTIMISTIC",
        "inventory.locking.max-optimistic-retries=15"
})
class DbOptimisticReservationTest extends AbstractIntegrationTest {

    private static final String STORE_ID = "store-opt-01";
    private static final String SKU_ID = "MILK-1L";
    private static final int INITIAL_STOCK = 10;

    @Autowired private StoreService storeService;
    @Autowired private InventoryService inventoryService;
    @Autowired private ReservationService reservationService;
    @Autowired private DbOptimisticReservationStrategy dbOptimisticReservationStrategy;
    @Autowired private StoreInventoryRepository storeInventoryRepository;
    @Autowired private InventoryReservationRepository inventoryReservationRepository;
    @Autowired private InventoryLedgerRepository inventoryLedgerRepository;
    @Autowired private DarkStoreRepository darkStoreRepository;

    @BeforeEach
    void setUp() {
        inventoryReservationRepository.deleteAll();
        storeInventoryRepository.deleteAll();
        inventoryLedgerRepository.deleteAll();
        darkStoreRepository.deleteAll();
        dbOptimisticReservationStrategy.resetMetrics();

        storeService.registerStore(new RegisterStoreRequest(
                STORE_ID, "Optimistic Test Store", 12.9716, 77.5946, new BigDecimal("3.00")
        ));
        inventoryService.restock(new RestockRequest(
                STORE_ID, SKU_ID, "Fresh Milk 1L", INITIAL_STOCK, "mgr-test", "SEED-OPT-1"
        ));
    }

    @Test
    void outOfStock_shouldFailFastWithoutOptimisticRetries() {
        ReservationRequest request = new ReservationRequest(
                STORE_ID,
                "cust-opt-oos",
                List.of(new ReservationItemRequest(SKU_ID, INITIAL_STOCK + 1))
        );

        assertThatThrownBy(() -> reservationService.createReservation(request, "idem-opt-oos-01"))
                .isInstanceOf(InsufficientStockException.class);

        assertThat(dbOptimisticReservationStrategy.getTotalRetryCount()).isZero();
        assertThat(dbOptimisticReservationStrategy.getExhaustedRetryCount()).isZero();
    }

    @Test
    void concurrentReservations_shouldRetryOnVersionConflictAndPreventOverselling() throws InterruptedException {
        int threads = 10;
        CountDownLatch readyLatch = new CountDownLatch(threads);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threads);

        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger responseRetrySum = new AtomicInteger(0);
        Queue<String> errors = new ConcurrentLinkedQueue<>();

        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                executor.submit(() -> {
                    try {
                        ReservationRequest request = new ReservationRequest(
                                STORE_ID,
                                "cust-opt-" + idx,
                                List.of(new ReservationItemRequest(SKU_ID, 1))
                        );

                        readyLatch.countDown();
                        startLatch.await();

                        ReservationResponse response = reservationService.createReservation(
                                request, "idem-opt-conc-" + idx
                        );

                        assertThat(response.strategyUsed()).isEqualTo("DB_OPTIMISTIC");
                        successCount.incrementAndGet();
                        responseRetrySum.addAndGet(response.retryAttempts());
                    } catch (Throwable ex) {
                        errors.add(ex.getClass().getSimpleName() + ": " + ex.getMessage());
                    } finally {
                        doneLatch.countDown();
                    }
                });
            }

            assertThat(readyLatch.await(10, TimeUnit.SECONDS)).isTrue();
            startLatch.countDown();
            assertThat(doneLatch.await(30, TimeUnit.SECONDS)).isTrue();
        }

        StoreInventory finalInv = storeInventoryRepository
                .findById(new StoreInventoryId(STORE_ID, SKU_ID))
                .orElseThrow();

        assertThat(errors).isEmpty();
        assertThat(successCount.get()).isEqualTo(INITIAL_STOCK);
        assertThat(finalInv.getAvailableQty()).isZero();
        assertThat(finalInv.getReservedQty()).isEqualTo(INITIAL_STOCK);
        assertThat(dbOptimisticReservationStrategy.getTotalRetryCount()).isGreaterThan(0);
        assertThat(responseRetrySum.get()).isEqualTo((int) dbOptimisticReservationStrategy.getTotalRetryCount());
    }
}
