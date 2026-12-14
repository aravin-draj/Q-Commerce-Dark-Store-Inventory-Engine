package io.github.aravin_draj.qcommerce.inventory_service;

import io.github.aravin_draj.qcommerce.inventory_service.domain.InventoryLedger;
import io.github.aravin_draj.qcommerce.inventory_service.domain.InventoryReservation;
import io.github.aravin_draj.qcommerce.inventory_service.domain.LedgerReason;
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

class ConfirmVsReleaseRaceTest extends AbstractIntegrationTest {

    private static final String STORE_ID = "store-race-01";
    private static final String SKU_A = "MILK-1L";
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
                STORE_ID, "Confirm vs Release Race Store", 12.9716, 77.5946, new BigDecimal("3.00")
        ));
        inventoryService.restock(new RestockRequest(
                STORE_ID, SKU_A, "Fresh Milk 1L", INITIAL_STOCK, "mgr-test", "SEED-RACE-A"
        ));
    }

    @Test
    void concurrentConfirmAndExpire_shouldEndInExactlyOneTerminalState() throws InterruptedException {
        int targetQty = 4;
        int bystanderQty = 4;

        ReservationResponse target = reservationService.createReservation(
                new ReservationRequest(STORE_ID, "cust-target",
                        List.of(new ReservationItemRequest(SKU_A, targetQty))),
                "idem-race-target-01"
        );
        reservationService.createReservation(
                new ReservationRequest(STORE_ID, "cust-bystander",
                        List.of(new ReservationItemRequest(SKU_A, bystanderQty))),
                "idem-race-bystander-01"
        );

        CountDownLatch readyLatch = new CountDownLatch(THREAD_COUNT);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(THREAD_COUNT);

        AtomicInteger confirmWins = new AtomicInteger(0);
        AtomicInteger expireWins = new AtomicInteger(0);
        AtomicInteger skippedCount = new AtomicInteger(0);
        Queue<String> unexpectedErrors = new ConcurrentLinkedQueue<>();

        try (ExecutorService executor = Executors.newFixedThreadPool(THREAD_COUNT)) {
            for (int i = 0; i < THREAD_COUNT; i++) {
                boolean isConfirm = (i % 2 == 0);
                executor.submit(() -> {
                    try {
                        readyLatch.countDown();
                        startLatch.await();

                        if (isConfirm) {
                            if (reservationService.confirm(target.reservationId())) {
                                confirmWins.incrementAndGet();
                            } else {
                                skippedCount.incrementAndGet();
                            }
                        } else {
                            if (reservationService.release(target.reservationId(), ReservationStatus.EXPIRED)) {
                                expireWins.incrementAndGet();
                            } else {
                                skippedCount.incrementAndGet();
                            }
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
        List<InventoryLedger> ledgerEntries = inventoryLedgerRepository
                .findByStoreIdAndSkuIdOrderByLedgerIdAsc(STORE_ID, SKU_A);

        assertThat(unexpectedErrors).isEmpty();
        assertThat(confirmWins.get() + expireWins.get()).isEqualTo(1);
        assertThat(skippedCount.get()).isEqualTo(THREAD_COUNT - 1);
        assertThat(finalTarget.getStatus()).isIn(ReservationStatus.CONFIRMED, ReservationStatus.EXPIRED);
        assertThat(finalInv.getReservedQty()).isEqualTo(bystanderQty);

        if (finalTarget.getStatus() == ReservationStatus.CONFIRMED) {
            assertThat(confirmWins.get()).isEqualTo(1);
            assertThat(expireWins.get()).isZero();
            assertThat(finalInv.getAvailableQty()).isEqualTo(INITIAL_STOCK - targetQty - bystanderQty); // 2
            assertThat(ledgerEntries).hasSize(2); // RESTOCK + SALE
            InventoryLedger sale = ledgerEntries.get(1);
            assertThat(sale.getReason()).isEqualTo(LedgerReason.SALE);
            assertThat(sale.getDelta()).isEqualTo(-targetQty);
            assertThat(sale.getReferenceId()).isEqualTo(target.reservationId());
            assertThat(sale.getActorId()).isEqualTo("cust-target");
        } else {
            assertThat(confirmWins.get()).isZero();
            assertThat(expireWins.get()).isEqualTo(1);
            assertThat(finalInv.getAvailableQty()).isEqualTo(INITIAL_STOCK - bystanderQty); // 6
            assertThat(ledgerEntries).hasSize(1); // RESTOCK only
        }

        int ledgerSum = ledgerEntries.stream().mapToInt(InventoryLedger::getDelta).sum();
        assertThat(ledgerSum).isEqualTo(finalInv.getAvailableQty() + finalInv.getReservedQty());
    }
}