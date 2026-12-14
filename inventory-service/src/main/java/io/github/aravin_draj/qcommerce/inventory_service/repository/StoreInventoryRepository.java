package io.github.aravin_draj.qcommerce.inventory_service.repository;

import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreInventory;
import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreInventoryId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface StoreInventoryRepository extends JpaRepository<StoreInventory, StoreInventoryId> {

    List<StoreInventory> findByIdStoreId(String storeId);

    /**
     * INTENTIONALLY UNSAFE (NO LOCK / NO VERSION CHECK) — used ONLY by NaiveReservationStrategy
     * to demonstrate lost updates and overselling under concurrency while @Version remains mapped
     * on StoreInventory for DbOptimisticReservationStrategy.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE store_inventory
            SET available_qty = :availableQty,
                reserved_qty = :reservedQty,
                updated_at = CURRENT_TIMESTAMP
            WHERE store_id = :storeId
              AND sku_id = :skuId
            """, nativeQuery = true)
    int updateQuantitiesWithoutLock(
            @Param("storeId") String storeId,
            @Param("skuId") String skuId,
            @Param("availableQty") int availableQty,
            @Param("reservedQty") int reservedQty
    );

    /**
     * Atomically reserves stock in a single conditional SQL UPDATE.
     * Prevents lost updates and overselling by locking the row during UPDATE and
     * re-evaluating available_qty >= :quantity against the latest committed value.
     *
     * @return 1 if stock was reserved, 0 if stock was insufficient or SKU does not exist
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE store_inventory
            SET available_qty = available_qty - :quantity,
                reserved_qty  = reserved_qty + :quantity,
                version       = version + 1,
                updated_at    = CURRENT_TIMESTAMP
            WHERE store_id = :storeId
              AND sku_id = :skuId
              AND available_qty >= :quantity
            """, nativeQuery = true)
    int reserveStockAtomically(
            @Param("storeId") String storeId,
            @Param("skuId") String skuId,
            @Param("quantity") int quantity
    );

    /**
     * Finalizes a confirmed reservation by permanently removing held units from reserved_qty.
     * (available_qty was already reduced when the reservation was created.)
     *
     * @return 1 if reserved_qty was decremented, 0 if row missing or reserved_qty insufficient
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE store_inventory
            SET reserved_qty = reserved_qty - :quantity,
                version      = version + 1,
                updated_at   = CURRENT_TIMESTAMP
            WHERE store_id = :storeId
              AND sku_id = :skuId
              AND reserved_qty >= :quantity
            """, nativeQuery = true)
    int confirmReservedStock(
            @Param("storeId") String storeId,
            @Param("skuId") String skuId,
            @Param("quantity") int quantity
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE store_inventory
        SET available_qty = available_qty + :quantity,
            reserved_qty  = reserved_qty - :quantity,
            version       = version + 1,
            updated_at    = CURRENT_TIMESTAMP
        WHERE store_id = :storeId
          AND sku_id = :skuId
          AND reserved_qty >= :quantity
        """, nativeQuery = true)
    int releaseReservedStock(
            @Param("storeId") String storeId,
            @Param("skuId") String skuId,
            @Param("quantity") int quantity
    );
}
