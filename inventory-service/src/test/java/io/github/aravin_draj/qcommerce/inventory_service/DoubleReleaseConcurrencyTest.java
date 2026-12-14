package io.github.aravin_draj.qcommerce.inventory_service;

import io.github.aravin_draj.qcommerce.inventory_service.domain.InventoryReservation;
import io.github.aravin_draj.qcommerce.inventory_service.domain.ReservationStatus;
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
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class DoubleReleaseConcurrencyTest extends AbstractIntegrationTest {

    private static final String STORE_ID = "store-release-01";
    private static final String SKU_A = "MILK-1L";
    private static final String SKU_B = "BREAD-WW";
    private static final int INITIAL_STOCK = 10;
    private static final int THREAD_COUNT = 20;

    @Autowired private StoreService storeService;
    @Autowired private InventoryService inventoryService;
    @Autowired private ReservationService reservationService;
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

        storeService.registerStore(new RegisterStoreRequest(
                STORE_ID, "Double Release Test Store", 12.9716, 77.5946, new BigDecimal("3.00")
        ));
        inventoryService.restock(new RestockRequest(
                STORE_ID, SKU_A, "Fresh Milk 1L", INITIAL_STOCK, "mgr-test", "SEED-REL-A"
        ));
        inventoryService.restock(new RestockRequest(
                STORE_ID, SKU_B, "Whole Wheat Bread", INITIAL_STOCK, "mgr-test", "SEED-REL-B"
        ));
    }

    @Test
    void concurrentReleaseAndExpire_shouldRestoreStockExactlyOnce() throws InterruptedException {
        int targetQty = 4;
        int bystanderQty = 4; // keeps reserved_qty >= 2 * targetQty so only the state guard stops double-release

        ReservationResponse target = reservationService.createReservation(
                new ReservationRequest(STORE_ID, "cust-target",
                        List.of(new ReservationItemRequest(SKU_A, targetQty))),
                "idem-rel-target-01"
        );
        reservationService.createReservation(
                new ReservationRequest(STORE_ID, "cust-bystander",
                        List.of(new ReservationItemRequest(SKU_A, bystanderQty))),
                "idem-rel-bystander-01"
        );

        CountDownLatch readyLatch = new CountDownLatch(THREAD_COUNT);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(THREAD_COUNT);

        AtomicInteger wonCount = new AtomicInteger(0);
        AtomicInteger skippedCount = new AtomicInteger(0);
        Queue<String> unexpectedErrors = new ConcurrentLinkedQueue<>();

        try (ExecutorService executor = Executors.newFixedThreadPool(THREAD_COUNT)) {
            for (int i = 0; i < THREAD_COUNT; i++) {
                ReservationStatus statusToApply = (i % 2 == 0)
                        ? ReservationStatus.RELEASED
                        : ReservationStatus.EXPIRED;

                executor.submit(() -> {
                    try {
                        readyLatch.countDown();
                        startLatch.await();

                        boolean won = reservationService.release(target.reservationId(), statusToApply);
                        if (won) {
                            wonCount.incrementAndGet();
                        } else {
                            skippedCount.incrementAndGet();
                        }
                    } catch (Throwable ex) {
                        unexpectedErrors.add(ex.getClass().getSimpleName() + ": " + ex.getMessage());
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
                .findById(new StoreInventoryId(STORE_ID, SKU_A))
                .orElseThrow();
        InventoryReservation finalTarget = inventoryReservationRepository
                .findById(target.reservationId())
                .orElseThrow();

        assertThat(unexpectedErrors).isEmpty();
        assertThat(wonCount.get()).isEqualTo(1);
        assertThat(skippedCount.get()).isEqualTo(THREAD_COUNT - 1);
        assertThat(finalTarget.getStatus()).isIn(ReservationStatus.RELEASED, ReservationStatus.EXPIRED);
        assertThat(finalInv.getAvailableQty()).isEqualTo(INITIAL_STOCK - bystanderQty); // 6
        assertThat(finalInv.getReservedQty()).isEqualTo(bystanderQty);                  // 4
        assertThat(inventoryLedgerRepository.count()).isEqualTo(2); // only the 2 RESTOCK rows
    }
}