package io.github.aravin_draj.qcommerce.inventory_service.repository;

import io.github.aravin_draj.qcommerce.inventory_service.domain.InventoryLedger;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface InventoryLedgerRepository extends JpaRepository<InventoryLedger, Long> {

    List<InventoryLedger> findByStoreIdAndSkuIdOrderByLedgerIdAsc(String storeId, String skuId);

    @Query(value = """
        SELECT COALESCE(si.store_id, il.store_id) || ':' || COALESCE(si.sku_id, il.sku_id)
        FROM store_inventory si
        FULL OUTER JOIN (
            SELECT store_id, sku_id, SUM(delta) AS ledger_sum
            FROM inventory_ledger
            GROUP BY store_id, sku_id
        ) il
          ON si.store_id = il.store_id
         AND si.sku_id   = il.sku_id
        WHERE COALESCE(si.available_qty, 0) + COALESCE(si.reserved_qty, 0) <> COALESCE(il.ledger_sum, 0)
        """, nativeQuery = true)
    List<String> findLedgerDriftedStoreSkus();
}
