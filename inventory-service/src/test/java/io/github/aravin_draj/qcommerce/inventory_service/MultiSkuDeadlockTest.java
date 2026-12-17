package io.github.aravin_draj.qcommerce.inventory_service;

import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreInventory;
import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreInventoryId;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.RegisterStoreRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationItemRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationResponse;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.RestockRequest;
import io.github.aravin_draj.qcommerce.inventory_service.repository.DarkStoreRepository;
import io.github.aravin_draj.qcommerce.inventory_service.repository.InventoryLedgerRepository;
import io.github.aravin_draj.qcommerce.inventory_service.repository.InventoryReservationItemRepository;
import io.github.aravin_draj.qcommerce.inventory_service.repository.InventoryReservationRepository;
import io.github.aravin_draj.qcommerce.inventory_service.repository.StoreInventoryRepository;
import io.github.aravin_draj.qcommerce.inventory_service.service.InventoryService;
import io.github.aravin_draj.qcommerce.inventory_service.service.ReservationService;
import io.github.aravin_draj.qcommerce.inventory_service.service.StoreService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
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

@TestPropertySource(properties = {
        "inventory.locking.strategy=REDISSON_LOCK",
        "inventory.locking.wait-timeout-ms=10000"
})
class MultiSkuDeadlockTest extends AbstractIntegrationTest {

    private static final String STORE_ID = "store-deadlock-01";
    private static final String SKU_A = "SKU-A";
    private static final String SKU_B = "SKU-B";
    private static final int THREADS_PER_GROUP = 5;
    private static final int TOTAL_THREADS = THREADS_PER_GROUP * 2;
    private static final int ITERATIONS_PER_THREAD = 30;
    private static final int TOTAL_RESERVATIONS = TOTAL_THREADS * ITERATIONS_PER_THREAD; // 300

    @Autowired private StoreService storeService;
    @Autowired private InventoryService inventoryService;
    @Autowired private ReservationService reservationService;
    @Autowired private StoreInventoryRepository storeInventoryRepository;
    @Autowired private InventoryReservationRepository inventoryReservationRepository;
    @Autowired private InventoryReservationItemRepository inventoryReservationItemRepository;
    @Autowired private InventoryLedgerRepository inventoryLedgerRepository;
    @Autowired private DarkStoreRepository darkStoreRepository;

    @BeforeEach
    void setUp() {
        inventoryReservationRepository.deleteAll();
        storeInventoryRepository.deleteAll();
        inventoryLedgerRepository.deleteAll();
        darkStoreRepository.deleteAll();

        storeService.registerStore(new RegisterStoreRequest(
                STORE_ID, "Deadlock Test Store", 12.9716, 77.5946, new BigDecimal("3.00")
        ));
        inventoryService.restock(new RestockRequest(
                STORE_ID, SKU_A, "Item A", TOTAL_RESERVATIONS, "mgr-test", "SEED-DL-A"
        ));
        inventoryService.restock(new RestockRequest(
                STORE_ID, SKU_B, "Item B", TOTAL_RESERVATIONS, "mgr-test", "SEED-DL-B"
        ));
    }

    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    void overlappingOppositeOrderCarts_shouldFinishWithoutDeadlockOrTimeout() throws InterruptedException {
        CountDownLatch readyLatch = new CountDownLatch(TOTAL_THREADS);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(TOTAL_THREADS);

        AtomicInteger successCount = new AtomicInteger(0);
        Queue<String> errors = new ConcurrentLinkedQueue<>();

        try (ExecutorService executor = Executors.newFixedThreadPool(TOTAL_THREADS)) {
            for (int t = 0; t < TOTAL_THREADS; t++) {
                final int threadIdx = t;
                final boolean reverseOrder = (t % 2 == 1); // Group 1: (A, B), Group 2: (B, A)

                executor.submit(() -> {
                    try {
                        readyLatch.countDown();
                        startLatch.await();

                        for (int iter = 0; iter < ITERATIONS_PER_THREAD; iter++) {
                            List<ReservationItemRequest> items = reverseOrder
                                    ? List.of(new ReservationItemRequest(SKU_B, 1), new ReservationItemRequest(SKU_A, 1))
                                    : List.of(new ReservationItemRequest(SKU_A, 1), new ReservationItemRequest(SKU_B, 1));

                            ReservationRequest request = new ReservationRequest(
                                    STORE_ID,
                                    "cust-dl-" + threadIdx,
                                    items
                            );

                            ReservationResponse response = reservationService.createReservation(
                                    request,
                                    "idem-dl-" + threadIdx + "-" + iter
                            );

                            assertThat(response.strategyUsed()).isEqualTo("REDISSON_LOCK");
                            successCount.incrementAndGet();
                        }
                    } catch (Throwable ex) {
                        errors.add("thread-" + threadIdx + ": " + ex.getClass().getSimpleName() + ": " + ex.getMessage());
                    } finally {
                        doneLatch.countDown();
                    }
                });
            }

            assertThat(readyLatch.await(10, TimeUnit.SECONDS)).isTrue();
            startLatch.countDown();
            assertThat(doneLatch.await(25, TimeUnit.SECONDS)).isTrue();
        }

        StoreInventory invA = storeInventoryRepository.findById(new StoreInventoryId(STORE_ID, SKU_A)).orElseThrow();
        StoreInventory invB = storeInventoryRepository.findById(new StoreInventoryId(STORE_ID, SKU_B)).orElseThrow();

        assertThat(errors).isEmpty();
        assertThat(successCount.get()).isEqualTo(TOTAL_RESERVATIONS);
        assertThat(invA.getAvailableQty()).isZero();
        assertThat(invA.getReservedQty()).isEqualTo(TOTAL_RESERVATIONS);
        assertThat(invB.getAvailableQty()).isZero();
        assertThat(invB.getReservedQty()).isEqualTo(TOTAL_RESERVATIONS);
        assertThat(inventoryReservationRepository.count()).isEqualTo(TOTAL_RESERVATIONS);
        assertThat(inventoryReservationItemRepository.count()).isEqualTo(TOTAL_RESERVATIONS * 2L);
    }
}