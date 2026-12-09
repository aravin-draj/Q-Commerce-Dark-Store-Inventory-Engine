package io.github.aravin_draj.qcommerce.inventory_service;

import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreInventory;
import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreInventoryId;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.RegisterStoreRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationItemRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.RestockRequest;
import io.github.aravin_draj.qcommerce.inventory_service.exception.InsufficientStockException;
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

class OversellingConcurrencyTest extends AbstractIntegrationTest {

    private static final String STORE_ID = "store-flash-01";
    private static final String SKU_ID = "MILK-1L";
    private static final int INITIAL_STOCK = 10;
    private static final int THREAD_COUNT = 50;

    @Autowired
    private StoreService storeService;

    @Autowired
    private InventoryService inventoryService;

    @Autowired
    private ReservationService reservationService;

    @Autowired
    private StoreInventoryRepository storeInventoryRepository;

    @Autowired
    private InventoryReservationRepository inventoryReservationRepository;

    @Autowired
    private InventoryLedgerRepository inventoryLedgerRepository;

    @Autowired
    private DarkStoreRepository darkStoreRepository;

    @BeforeEach
    void setUp() {
        // Delete children before parent dark_stores (ON DELETE RESTRICT)
        inventoryReservationRepository.deleteAll();
        storeInventoryRepository.deleteAll();
        inventoryLedgerRepository.deleteAll();
        darkStoreRepository.deleteAll();

        storeService.registerStore(new RegisterStoreRequest(
                STORE_ID,
                "Flash Sale Dark Store",
                12.9716,
                77.5946,
                new BigDecimal("3.00")
        ));

        inventoryService.restock(new RestockRequest(
                STORE_ID,
                SKU_ID,
                "Fresh Milk 1L",
                INITIAL_STOCK,
                "mgr-test",
                "SEED-001"
        ));
    }

    @Test
    void concurrentReservations_shouldNotOversellLast10Units() throws InterruptedException {
        CountDownLatch readyLatch = new CountDownLatch(THREAD_COUNT);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(THREAD_COUNT);

        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger conflictCount = new AtomicInteger(0);
        Queue<String> unexpectedErrors = new ConcurrentLinkedQueue<>();

        try (ExecutorService executor = Executors.newFixedThreadPool(THREAD_COUNT)) {
            for (int i = 0; i < THREAD_COUNT; i++) {
                final int threadIdx = i;
                executor.submit(() -> {
                    try {
                        ReservationRequest request = new ReservationRequest(
                                STORE_ID,
                                "cust-" + threadIdx,
                                List.of(new ReservationItemRequest(SKU_ID, 1))
                        );
                        String idempotencyKey = "idem-flash-" + threadIdx;

                        // Wait until all 50 threads are ready at the starting line
                        readyLatch.countDown();
                        startLatch.await();

                        reservationService.createReservation(request, idempotencyKey);
                        successCount.incrementAndGet();

                    } catch (InsufficientStockException | IllegalStateException ex) {
                        // Clean "Insufficient available stock" conflict
                        conflictCount.incrementAndGet();
                    }
                     catch (Exception ex) {
                        // Unexpected concurrency exceptions (e.g., optimistic lock failure, constraint violation)
                        unexpectedErrors.add(ex.getClass().getSimpleName() + ": " + ex.getMessage());
                    } finally {
                        doneLatch.countDown();
                    }
                });
            }

            // Wait for all 50 threads to reach the starting line, then fire together
            assertThat(readyLatch.await(10, TimeUnit.SECONDS)).isTrue();
            startLatch.countDown();

            // Wait for all 50 threads to finish
            assertThat(doneLatch.await(30, TimeUnit.SECONDS)).isTrue();
        }

        StoreInventory finalInventory = storeInventoryRepository
                .findById(new StoreInventoryId(STORE_ID, SKU_ID))
                .orElseThrow();
        long reservationRows = inventoryReservationRepository.count();

        System.out.printf(
                """
                === CONCURRENCY TEST RESULT ===
                Initial Stock        : %d
                Concurrent Threads   : %d
                Successful Reserves  : %d
                Clean 409 Conflicts  : %d
                Unexpected Errors    : %d %s
                Final available_qty  : %d
                Final reserved_qty   : %d
                DB Reservation Rows  : %d
                ===============================%n""",
                INITIAL_STOCK,
                THREAD_COUNT,
                successCount.get(),
                conflictCount.get(),
                unexpectedErrors.size(),
                unexpectedErrors.isEmpty() ? "" : "(sample: " + unexpectedErrors.peek() + ")",
                finalInventory.getAvailableQty(),
                finalInventory.getReservedQty(),
                reservationRows
        );

        assertThat(unexpectedErrors)
                .as("No unexpected exceptions (optimistic lock crashes, DB constraint violations, etc.) should occur")
                .isEmpty();
        assertThat(successCount.get())
                .as("Exactly 10 reservations should succeed for 10 units of stock")
                .isEqualTo(INITIAL_STOCK);
        assertThat(conflictCount.get())
                .as("Remaining 40 threads should fail cleanly with out-of-stock conflict")
                .isEqualTo(THREAD_COUNT - INITIAL_STOCK);
        assertThat(finalInventory.getAvailableQty()).isEqualTo(0);
        assertThat(finalInventory.getReservedQty()).isEqualTo(INITIAL_STOCK);
        assertThat(reservationRows).isEqualTo(INITIAL_STOCK);
    }
}