package io.github.aravin_draj.qcommerce.inventory_service;

import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreInventory;
import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreInventoryId;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.RegisterStoreRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationItemRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationResponse;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.RestockRequest;
import io.github.aravin_draj.qcommerce.inventory_service.exception.InsufficientStockException;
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
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.util.List;
import java.util.NoSuchElementException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MultiSkuCartIntegrationTest extends AbstractIntegrationTest {

    private static final String STORE_ID = "store-cart-01";
    private static final String SKU_A = "SKU-A";
    private static final String SKU_B = "SKU-B";
    private static final int SKU_A_INITIAL = 10;
    private static final int SKU_B_INITIAL = 1;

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
    private InventoryReservationItemRepository inventoryReservationItemRepository;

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
                "Multi-SKU Cart Store",
                12.9716,
                77.5946,
                new BigDecimal("3.00")
        ));

        inventoryService.restock(new RestockRequest(
                STORE_ID,
                SKU_A,
                "In-Stock Item A",
                SKU_A_INITIAL,
                "mgr-test",
                "SEED-CART-A"
        ));

        inventoryService.restock(new RestockRequest(
                STORE_ID,
                SKU_B,
                "Low-Stock Item B",
                SKU_B_INITIAL,
                "mgr-test",
                "SEED-CART-B"
        ));
    }

    @Test
    void multiSkuCart_whenAllItemsInStock_shouldReserveAllAndPersistItems() {
        ReservationRequest request = new ReservationRequest(
                STORE_ID,
                "cust-cart-1",
                List.of(
                        new ReservationItemRequest(SKU_B, 1),
                        new ReservationItemRequest(SKU_A, 4)
                )
        );

        ReservationResponse response = reservationService.createReservation(request, "idem-cart-ok-01");

        StoreInventory invA = storeInventoryRepository.findById(new StoreInventoryId(STORE_ID, SKU_A)).orElseThrow();
        StoreInventory invB = storeInventoryRepository.findById(new StoreInventoryId(STORE_ID, SKU_B)).orElseThrow();

        assertThat(response.items()).hasSize(2);
        assertThat(invA.getAvailableQty()).isEqualTo(6);
        assertThat(invA.getReservedQty()).isEqualTo(4);
        assertThat(invB.getAvailableQty()).isZero();
        assertThat(invB.getReservedQty()).isEqualTo(1);
        assertThat(inventoryReservationRepository.count()).isEqualTo(1);
        assertThat(inventoryReservationItemRepository.count()).isEqualTo(2);
    }

    @Test
    void partialFailure_whenSecondSkuOutOfStock_shouldRollBackEarlierSkuDeduction() {
        // SKU-A sorts before SKU-B, so SKU-A is deducted first in PostgreSQL,
        // then SKU-B fails (requested 5 > available 1) and must roll back SKU-A.
        ReservationRequest request = new ReservationRequest(
                STORE_ID,
                "cust-cart-fail-1",
                List.of(
                        new ReservationItemRequest(SKU_A, 4),
                        new ReservationItemRequest(SKU_B, 5)
                )
        );

        assertThatThrownBy(() -> reservationService.createReservation(request, "idem-cart-fail-01"))
                .isInstanceOf(InsufficientStockException.class);

        StoreInventory invA = storeInventoryRepository.findById(new StoreInventoryId(STORE_ID, SKU_A)).orElseThrow();
        StoreInventory invB = storeInventoryRepository.findById(new StoreInventoryId(STORE_ID, SKU_B)).orElseThrow();

        assertThat(invA.getAvailableQty()).isEqualTo(SKU_A_INITIAL);
        assertThat(invA.getReservedQty()).isZero();
        assertThat(invB.getAvailableQty()).isEqualTo(SKU_B_INITIAL);
        assertThat(invB.getReservedQty()).isZero();
        assertThat(inventoryReservationRepository.count()).isZero();
        assertThat(inventoryReservationItemRepository.count()).isZero();
    }

    @Test
    void partialFailure_whenSecondSkuDoesNotExist_shouldRollBackEarlierSkuDeduction() {
        // SKU-A sorts before SKU-MISSING, so SKU-A is deducted first, then rolled back on 404.
        ReservationRequest request = new ReservationRequest(
                STORE_ID,
                "cust-cart-missing-1",
                List.of(
                        new ReservationItemRequest(SKU_A, 3),
                        new ReservationItemRequest("SKU-MISSING", 1)
                )
        );

        assertThatThrownBy(() -> reservationService.createReservation(request, "idem-cart-missing-01"))
                .isInstanceOf(NoSuchElementException.class);

        StoreInventory invA = storeInventoryRepository.findById(new StoreInventoryId(STORE_ID, SKU_A)).orElseThrow();

        assertThat(invA.getAvailableQty()).isEqualTo(SKU_A_INITIAL);
        assertThat(invA.getReservedQty()).isZero();
        assertThat(inventoryReservationRepository.count()).isZero();
        assertThat(inventoryReservationItemRepository.count()).isZero();
    }
}