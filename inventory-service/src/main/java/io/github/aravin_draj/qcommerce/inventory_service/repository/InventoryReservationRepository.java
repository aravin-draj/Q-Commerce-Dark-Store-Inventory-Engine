package io.github.aravin_draj.qcommerce.inventory_service.repository;

import io.github.aravin_draj.qcommerce.inventory_service.domain.InventoryReservation;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface InventoryReservationRepository extends JpaRepository<InventoryReservation, String> {

    @EntityGraph(attributePaths = "items")
    Optional<InventoryReservation> findByIdempotencyKey(String idempotencyKey);
}