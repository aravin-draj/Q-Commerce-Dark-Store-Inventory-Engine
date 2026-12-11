package io.github.aravin_draj.qcommerce.inventory_service.service;

import io.github.aravin_draj.qcommerce.inventory_service.domain.DarkStore;
import io.github.aravin_draj.qcommerce.inventory_service.domain.InventoryReservation;
import io.github.aravin_draj.qcommerce.inventory_service.domain.InventoryReservationItem;
import io.github.aravin_draj.qcommerce.inventory_service.domain.ReservationStatus;
import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreStatus;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationItemRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.ReservationResponse;
import io.github.aravin_draj.qcommerce.inventory_service.exception.InsufficientStockException;
import io.github.aravin_draj.qcommerce.inventory_service.locking.ReservationResult;
import io.github.aravin_draj.qcommerce.inventory_service.locking.ReservationStrategy;
import io.github.aravin_draj.qcommerce.inventory_service.repository.DarkStoreRepository;
import io.github.aravin_draj.qcommerce.inventory_service.repository.InventoryReservationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ReservationService {

    private static final Duration RESERVATION_TTL = Duration.ofMinutes(5);
    private static final String IDEMPOTENT_REPLAY_STRATEGY = "IDEMPOTENT_REPLAY";

    private final DarkStoreRepository darkStoreRepository;
    private final InventoryReservationRepository inventoryReservationRepository;
    private final ReservationStrategy reservationStrategy;
    private final TransactionTemplate transactionTemplate;

    public ReservationResponse createReservation(ReservationRequest request, String idempotencyKey) {
        ReservationRequest normalizedRequest = validateAndNormalize(request, idempotencyKey);
        String normalizedKey = idempotencyKey.trim();

        // 1. Fast path: return existing reservation if this Idempotency-Key was already committed
        Optional<InventoryReservation> existing = inventoryReservationRepository.findByIdempotencyKey(normalizedKey);
        if (existing.isPresent()) {
            log.info("Idempotent replay (pre-check) for idempotencyKey={}, reservationId={}",
                    normalizedKey, existing.get().getReservationId());
            return ReservationResponse.from(existing.get(), ReservationResult.of(IDEMPOTENT_REPLAY_STRATEGY));
        }

        // 2. Execute stock deduction + reservation insert inside its own transaction boundary.
        //    If a concurrent thread wins the unique constraint race, DataIntegrityViolationException
        //    rolls back this transaction cleanly (including stock deduction), and we catch it outside.
        try {
            return transactionTemplate.execute(status ->
                    executeNewReservation(normalizedRequest, normalizedKey));
        } catch (DataIntegrityViolationException | InsufficientStockException ex) {
            InventoryReservation winner = inventoryReservationRepository.findByIdempotencyKey(normalizedKey)
                    .orElseThrow(() -> ex);

            log.info("Idempotent replay (concurrent race resolved) for idempotencyKey={}, reservationId={}",
                    normalizedKey, winner.getReservationId());
            return ReservationResponse.from(winner, ReservationResult.of(IDEMPOTENT_REPLAY_STRATEGY));
        }
    }

    private ReservationResponse executeNewReservation(ReservationRequest normalizedRequest, String normalizedKey) {
        // Ensure the store exists and is actively accepting orders
        DarkStore store = darkStoreRepository.findById(normalizedRequest.storeId())
                .orElseThrow(() -> new NoSuchElementException(
                        "Dark store not found: " + normalizedRequest.storeId()));

        if (store.getStatus() != StoreStatus.ACTIVE) {
            throw new IllegalStateException(
                    "Dark store is not active: storeId=" + store.getStoreId()
                            + ", status=" + store.getStatus());
        }

        // Delegate stock locking & deduction to the active strategy
        ReservationResult strategyResult = reservationStrategy.reserve(normalizedRequest);

        // Persist the 5-minute RESERVED ticket and its cart item lines
        Instant now = Instant.now();
        InventoryReservation reservation = InventoryReservation.builder()
                .reservationId(UUID.randomUUID().toString())
                .storeId(normalizedRequest.storeId())
                .customerId(normalizedRequest.customerId())
                .idempotencyKey(normalizedKey)
                .status(ReservationStatus.RESERVED)
                .expiresAt(now.plus(RESERVATION_TTL))
                .build();

        for (ReservationItemRequest item : normalizedRequest.items()) {
            InventoryReservationItem lineItem = InventoryReservationItem.builder()
                    .skuId(item.skuId())
                    .quantity(item.quantity())
                    .build();
            reservation.addItem(lineItem);
        }

        // saveAndFlush forces INSERT inside this transaction so uq_reservation_idempotency
        // throws DataIntegrityViolationException immediately and triggers rollback of stock!
        InventoryReservation saved = inventoryReservationRepository.saveAndFlush(reservation);

        log.info("Created reservationId={}, storeId={}, customerId={}, items={}, strategy={}, expiresAt={}",
                saved.getReservationId(), saved.getStoreId(), saved.getCustomerId(),
                saved.getItems().size(), strategyResult.strategyUsed(), saved.getExpiresAt());

        return ReservationResponse.from(saved, strategyResult);
    }

    private ReservationRequest validateAndNormalize(ReservationRequest request, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key must not be blank");
        }
        if (idempotencyKey.trim().length() > 100) {
            throw new IllegalArgumentException("Idempotency-Key must be at most 100 characters");
        }
        if (request == null) {
            throw new IllegalArgumentException("Reservation request must not be null");
        }
        if (request.storeId() == null || request.storeId().isBlank()) {
            throw new IllegalArgumentException("storeId must not be blank");
        }
        if (request.customerId() == null || request.customerId().isBlank()) {
            throw new IllegalArgumentException("customerId must not be blank");
        }
        if (request.items() == null || request.items().isEmpty()) {
            throw new IllegalArgumentException("At least one item is required for reservation");
        }

        Set<String> seenSkus = new HashSet<>();
        List<ReservationItemRequest> normalizedItems = request.items().stream()
                .map(item -> {
                    if (item == null) {
                        throw new IllegalArgumentException("Reservation item must not be null");
                    }
                    if (item.skuId() == null || item.skuId().isBlank()) {
                        throw new IllegalArgumentException("skuId must not be blank");
                    }
                    if (item.quantity() == null || item.quantity() <= 0) {
                        throw new IllegalArgumentException("Reservation quantity must be > 0");
                    }
                    String trimmedSku = item.skuId().trim();
                    if (!seenSkus.add(trimmedSku)) {
                        throw new IllegalArgumentException("Duplicate skuId in reservation request: " + trimmedSku);
                    }
                    return new ReservationItemRequest(trimmedSku, item.quantity());
                })
                .toList();

        return new ReservationRequest(
                request.storeId().trim(),
                request.customerId().trim(),
                normalizedItems
        );
    }
}