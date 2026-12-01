package io.github.aravin_draj.qcommerce.inventory_service.repository;

import io.github.aravin_draj.qcommerce.inventory_service.domain.DarkStore;
import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface DarkStoreRepository extends JpaRepository<DarkStore, String> {
    List<DarkStore> findByStatus(StoreStatus status);

}
