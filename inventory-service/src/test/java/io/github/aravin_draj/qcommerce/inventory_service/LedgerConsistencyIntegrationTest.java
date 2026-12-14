package io.github.aravin_draj.qcommerce.inventory_service;

import io.github.aravin_draj.qcommerce.inventory_service.domain.InventoryLedger;
import io.github.aravin_draj.qcommerce.inventory_service.domain.LedgerReason;
import io.github.aravin_draj.qcommerce.inventory_service.domain.ReservationStatus;
import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreInventory;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.AdjustStockRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.RegisterStoreRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationItemRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationResponse;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LedgerConsistencyIntegrationTest extends AbstractIntegrationTest {

    private static final String STORE_1 = "store-ledger-01";
    private static final String STORE_2 = "store-ledger-02";
    private static final String SKU_A = "MILK-1L";
    private static final String SKU_B = "BREAD-WW";
    private static final String SKU_C = "EGGS-12";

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
                STORE_1, "Ledger Store 1", 12.9716, 77.5946, new BigDecimal("3.00")
        ));
        storeService.registerStore(new RegisterStoreRequest(
                STORE_2, "Ledger Store 2", 12.9352, 77.6245, new BigDecimal("3.00")
        ));
    }

    @Test
    void fullMixedLifecycleAndConcurrency_shouldKeepLedgerConsistentWithInventory() throws InterruptedException {
        // 1. Restocks + Adjustments (DAMAGE / SHRINKAGE)
        inventoryService.restock(new RestockRequest(STORE_1, SKU_A, "Fresh Milk 1L", 50, "mgr-1", "RS-1"));
        inventoryService.restock(new RestockRequest(STORE_1, SKU_A, "Fresh Milk 1L", 20, "mgr-1", "RS-2"));
        inventoryService.restock(new RestockRequest(STORE_1, SKU_B, "Whole Wheat Bread", 30, "mgr-1", "RS-3"));
        inventoryService.restock(new RestockRequest(STORE_2, SKU_C, "Eggs 12-pack", 25, "mgr-2", "RS-4"));

        inventoryService.adjust(new AdjustStockRequest(STORE_1, SKU_A, 3, LedgerReason.DAMAGE, "mgr-1", "DMG-1"));
        inventoryService.adjust(new AdjustStockRequest(STORE_1, SKU_B, 2, LedgerReason.SHRINKAGE, "mgr-1", "SHK-1"));

        // 2. Confirmed multi-SKU order
        ReservationResponse confirmed = reservationService.createReservation(
                new ReservationRequest(STORE_1, "cust-1", List.of(
                        new ReservationItemRequest(SKU_A, 5),
                        new ReservationItemRequest(SKU_B, 4)
                )),
                "idem-ledger-confirm-1"
        );
        assertThat(reservationService.confirm(confirmed.reservationId())).isTrue();

        // 3. Released & Expired holds
        ReservationResponse released = reservationService.createReservation(
                new ReservationRequest(STORE_1, "cust-2", List.of(
                        new ReservationItemRequest(SKU_A, 6),
                        new ReservationItemRequest(SKU_B, 3)
                )),
                "idem-ledger-release-1"
        );
        assertThat(reservationService.release(released.reservationId(), ReservationStatus.RELEASED)).isTrue();

        ReservationResponse expired = reservationService.createReservation(
                new ReservationRequest(STORE_2, "cust-3", List.of(
                        new ReservationItemRequest(SKU_C, 4)
                )),
                "idem-ledger-expire-1"
        );
        assertThat(reservationService.release(expired.reservationId(), ReservationStatus.EXPIRED)).isTrue();

        // 4. Open RESERVED hold (kept active to verify reserved_qty accounting)
        reservationService.createReservation(
                new ReservationRequest(STORE_1, "cust-4", List.of(
                        new ReservationItemRequest(SKU_A, 7)
                )),
                "idem-ledger-open-1"
        );

        // 5. Partial multi-SKU failure (must roll back SKU_A deduction cleanly)
        assertThatThrownBy(() -> reservationService.createReservation(
                new ReservationRequest(STORE_1, "cust-fail", List.of(
                        new ReservationItemRequest(SKU_A, 5),
                        new ReservationItemRequest(SKU_B, 999)
                )),
                "idem-ledger-partial-fail-1"
        )).isInstanceOf(InsufficientStockException.class);

        // 6. Concurrent races: confirm-vs-expire on one ticket + burst reservations on STORE_2/SKU_C
        ReservationResponse raceTicket = reservationService.createReservation(
                new ReservationRequest(STORE_1, "cust-race", List.of(
                        new ReservationItemRequest(SKU_A, 4),
                        new ReservationItemRequest(SKU_B, 2)
                )),
                "idem-ledger-race-1"
        );

        int threads = 16;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);

        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                executor.submit(() -> {
                    try {
                        ready.countDown();
                        start.await();

                        if (idx % 2 == 0) {
                            reservationService.confirm(raceTicket.reservationId());
                        } else {
                            reservationService.release(raceTicket.reservationId(), ReservationStatus.EXPIRED);
                        }

                        // Competing burst on STORE_2 SKU_C (plus duplicate idempotency retries)
                        reservationService.createReservation(
                                new ReservationRequest(STORE_2, "cust-burst-" + (idx % 4),
                                        List.of(new ReservationItemRequest(SKU_C, 3))),
                                "idem-burst-" + (idx % 4)
                        );
                    } catch (InsufficientStockException ignored) {
                        // expected when stock runs out
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
        }

        // 7. SQL reconciliation check across the entire DB (0 drifted store:sku pairs)
        assertThat(inventoryLedgerRepository.findLedgerDriftedStoreSkus()).isEmpty();

        // 8. Explicit per-SKU verification of all 3 invariants
        List<StoreInventory> allInventories = storeInventoryRepository.findAll();
        assertThat(allInventories).hasSize(3);

        for (StoreInventory inv : allInventories) {
            String storeId = inv.getId().getStoreId();
            String skuId = inv.getId().getSkuId();

            List<InventoryLedger> entries =
                    inventoryLedgerRepository.findByStoreIdAndSkuIdOrderByLedgerIdAsc(storeId, skuId);

            int ledgerSum = entries.stream().mapToInt(InventoryLedger::getDelta).sum();
            int saleUnitsFromLedger = -entries.stream()
                    .filter(e -> e.getReason() == LedgerReason.SALE)
                    .mapToInt(InventoryLedger::getDelta)
                    .sum();

            int openReservedItems = inventoryReservationRepository.sumItemQuantityByStoreSkuAndStatus(
                    storeId, skuId, ReservationStatus.RESERVED.name());
            int confirmedItems = inventoryReservationRepository.sumItemQuantityByStoreSkuAndStatus(
                    storeId, skuId, ReservationStatus.CONFIRMED.name());

            assertThat(inv.getAvailableQty() + inv.getReservedQty())
                    .as("Total stock must equal sum(ledger deltas) for %s:%s", storeId, skuId)
                    .isEqualTo(ledgerSum);

            assertThat(inv.getReservedQty())
                    .as("reserved_qty must equal sum of RESERVED items for %s:%s", storeId, skuId)
                    .isEqualTo(openReservedItems);

            assertThat(saleUnitsFromLedger)
                    .as("SALE ledger units must equal sum of CONFIRMED items for %s:%s", storeId, skuId)
                    .isEqualTo(confirmedItems);
        }
    }
}