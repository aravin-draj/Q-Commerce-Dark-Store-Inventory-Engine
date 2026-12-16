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
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class IdempotencyConcurrencyTest extends AbstractIntegrationTest {

    private static final String STORE_ID = "store-idem-01";
    private static final String SKU_ID = "BREAD-WW";
    private static final int INITIAL_STOCK = 50;
    private static final int RESERVE_QTY = 2;
    private static final int THREAD_COUNT = 20;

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
        inventoryReservationRepository.deleteAll();
        storeInventoryRepository.deleteAll();
        inventoryLedgerRepository.deleteAll();
        darkStoreRepository.deleteAll();

        storeService.registerStore(new RegisterStoreRequest(
                STORE_ID,
                "Idempotency Test Store",
                12.9716,
                77.5946,
                new BigDecimal("3.00")
        ));

        inventoryService.restock(new RestockRequest(
                STORE_ID,
                SKU_ID,
                "Whole Wheat Bread",
                INITIAL_STOCK,
                "mgr-test",
                "SEED-IDEM-001"
        ));
    }

    @Test
    void concurrentDuplicateIdempotencyKey_shouldCreateOnlyOneReservationAndDeductOnce() throws InterruptedException {
        String sharedKey = "idem-double-tap-001";
        CountDownLatch readyLatch = new CountDownLatch(THREAD_COUNT);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(THREAD_COUNT);

        Set<String> returnedReservationIds = ConcurrentHashMap.newKeySet();
        AtomicInteger createdCount = new AtomicInteger(0);
        AtomicInteger replayCount = new AtomicInteger(0);
        Queue<String> errors = new ConcurrentLinkedQueue<>();

        try (ExecutorService executor = Executors.newFixedThreadPool(THREAD_COUNT)) {
            for (int i = 0; i < THREAD_COUNT; i++) {
                executor.submit(() -> {
                    try {
                        ReservationRequest request = new ReservationRequest(
                                STORE_ID,
                                "cust-mobile-42",
                                List.of(new ReservationItemRequest(SKU_ID, RESERVE_QTY))
                        );

                        readyLatch.countDown();
                        startLatch.await();

                        ReservationResponse response = reservationService.createReservation(request, sharedKey);

                        // Verify items are eagerly loaded (no LazyInitializationException)
                        assertThat(response.items()).hasSize(1);
                        assertThat(response.items().getFirst().skuId()).isEqualTo(SKU_ID);
                        assertThat(response.items().getFirst().quantity()).isEqualTo(RESERVE_QTY);

                        returnedReservationIds.add(response.reservationId());
                        if ("IDEMPOTENT_REPLAY".equals(response.strategyUsed())) {
                            replayCount.incrementAndGet();
                        } else {
                            createdCount.incrementAndGet();
                        }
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

        StoreInventory finalInventory = storeInventoryRepository
                .findById(new StoreInventoryId(STORE_ID, SKU_ID))
                .orElseThrow();

        System.out.printf(
                """
                === IDEMPOTENCY TEST RESULT ===
                Concurrent Threads   : %d
                Primary Creations    : %d
                Idempotent Replays   : %d
                Errors               : %d %s
                Unique ReservationIds: %d
                DB Reservation Rows  : %d
                Final available_qty  : %d (expected %d)
                Final reserved_qty   : %d (expected %d)
                ===============================%n""",
                THREAD_COUNT,
                createdCount.get(),
                replayCount.get(),
                errors.size(),
                errors.isEmpty() ? "" : "(sample: " + errors.peek() + ")",
                returnedReservationIds.size(),
                inventoryReservationRepository.count(),
                finalInventory.getAvailableQty(), INITIAL_STOCK - RESERVE_QTY,
                finalInventory.getReservedQty(), RESERVE_QTY
        );

        assertThat(errors).isEmpty();
        assertThat(returnedReservationIds).hasSize(1);
        assertThat(createdCount.get()).isEqualTo(1);
        assertThat(replayCount.get()).isEqualTo(THREAD_COUNT - 1);
        assertThat(inventoryReservationRepository.count()).isEqualTo(1);
        assertThat(finalInventory.getAvailableQty()).isEqualTo(INITIAL_STOCK - RESERVE_QTY);
        assertThat(finalInventory.getReservedQty()).isEqualTo(RESERVE_QTY);
    }

    @Test
    void sequentialReplay_whenStockIsExhausted_shouldReturnOriginalReservation() {
        String key = "idem-last-unit-002";
        ReservationRequest request = new ReservationRequest(
                STORE_ID,
                "cust-mobile-99",
                List.of(new ReservationItemRequest(SKU_ID, INITIAL_STOCK))
        );

        // First call consumes all 50 units (available_qty -> 0)
        ReservationResponse first = reservationService.createReservation(request, key);

        // Retry after stock hit 0 must still return the original reservation, not 409
        ReservationResponse replay = reservationService.createReservation(request, key);

        StoreInventory finalInventory = storeInventoryRepository
                .findById(new StoreInventoryId(STORE_ID, SKU_ID))
                .orElseThrow();

        assertThat(first.strategyUsed()).isIn("ATOMIC_SQL", "DB_OPTIMISTIC", "REDISSON_LOCK");
        assertThat(replay.strategyUsed()).isEqualTo("IDEMPOTENT_REPLAY");
        assertThat(replay.reservationId()).isEqualTo(first.reservationId());
        assertThat(replay.items()).isEqualTo(first.items());
        assertThat(inventoryReservationRepository.count()).isEqualTo(1);
        assertThat(finalInventory.getAvailableQty()).isZero();
        assertThat(finalInventory.getReservedQty()).isEqualTo(INITIAL_STOCK);
    }

    @Test
    void concurrentDuplicateIdempotencyKey_whenRequestExhaustsAllStock_shouldReplayWinnerNotThrow409() throws InterruptedException {
        String sharedKey = "idem-concurrent-exhaust-003";
        CountDownLatch readyLatch = new CountDownLatch(THREAD_COUNT);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(THREAD_COUNT);

        Set<String> returnedReservationIds = ConcurrentHashMap.newKeySet();
        AtomicInteger createdCount = new AtomicInteger(0);
        AtomicInteger replayCount = new AtomicInteger(0);
        Queue<String> errors = new ConcurrentLinkedQueue<>();

        try (ExecutorService executor = Executors.newFixedThreadPool(THREAD_COUNT)) {
            for (int i = 0; i < THREAD_COUNT; i++) {
                executor.submit(() -> {
                    try {
                        ReservationRequest request = new ReservationRequest(
                                STORE_ID,
                                "cust-mobile-exhaust",
                                List.of(new ReservationItemRequest(SKU_ID, INITIAL_STOCK))
                        );

                        readyLatch.countDown();
                        startLatch.await();

                        ReservationResponse response = reservationService.createReservation(request, sharedKey);
                        returnedReservationIds.add(response.reservationId());

                        if ("IDEMPOTENT_REPLAY".equals(response.strategyUsed())) {
                            replayCount.incrementAndGet();
                        } else {
                            createdCount.incrementAndGet();
                        }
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

        StoreInventory finalInventory = storeInventoryRepository
                .findById(new StoreInventoryId(STORE_ID, SKU_ID))
                .orElseThrow();

        assertThat(errors).isEmpty();
        assertThat(returnedReservationIds).hasSize(1);
        assertThat(createdCount.get()).isEqualTo(1);
        assertThat(replayCount.get()).isEqualTo(THREAD_COUNT - 1);
        assertThat(inventoryReservationRepository.count()).isEqualTo(1);
        assertThat(finalInventory.getAvailableQty()).isZero();
        assertThat(finalInventory.getReservedQty()).isEqualTo(INITIAL_STOCK);
    }
}