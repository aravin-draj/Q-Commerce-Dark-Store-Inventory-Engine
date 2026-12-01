package io.github.aravin_draj.qcommerce.inventory_service.repository;

import io.github.aravin_draj.qcommerce.inventory_service.domain.InventoryReservationItem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface InventoryReservationItemRepository extends JpaRepository<InventoryReservationItem, Long> {

    List<InventoryReservationItem> findByReservationReservationId(String reservationId);
}
