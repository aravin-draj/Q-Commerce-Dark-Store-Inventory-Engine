package io.github.aravin_draj.qcommerce.inventory_service.repository;

import io.github.aravin_draj.qcommerce.inventory_service.domain.InventoryReservation;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface InventoryReservationRepository extends JpaRepository<InventoryReservation, String> {

    @EntityGraph(attributePaths = "items")
    Optional<InventoryReservation> findByIdempotencyKey(String idempotencyKey);

    @EntityGraph(attributePaths = "items")
    Optional<InventoryReservation> findWithItemsByReservationId(String reservationId);

    /**
     * Atomically transitions a reservation from RESERVED to CONFIRMED.
     *
     * @return 1 if this call won the transition, 0 if missing or already in another state
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE inventory_reservations
            SET status     = 'CONFIRMED',
                updated_at = CURRENT_TIMESTAMP
            WHERE reservation_id = :reservationId
              AND status = 'RESERVED'
            """, nativeQuery = true)
    int confirmIfReserved(@Param("reservationId") String reservationId);
}