package io.github.aravin_draj.qcommerce.inventory_service.repository;

import io.github.aravin_draj.qcommerce.inventory_service.domain.InventoryLedger;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface InventoryLedgerRepository extends JpaRepository<InventoryLedger, Long> {

    List<InventoryLedger> findByStoreIdAndSkuIdOrderByLedgerIdAsc(String storeId, String skuId);
}
