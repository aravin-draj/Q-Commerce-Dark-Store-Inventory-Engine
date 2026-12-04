package io.github.aravin_draj.qcommerce.inventory_service.service;

import io.github.aravin_draj.qcommerce.inventory_service.domain.DarkStore;
import io.github.aravin_draj.qcommerce.inventory_service.domain.StoreStatus;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.RegisterStoreRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.StoreResponse;
import io.github.aravin_draj.qcommerce.inventory_service.repository.DarkStoreRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class StoreService {

    private static final BigDecimal DEFAULT_RADIUS_KM = new BigDecimal("3.00");

    private final DarkStoreRepository darkStoreRepository;

    @Transactional
    public StoreResponse registerStore(RegisterStoreRequest request) {
        validateRequest(request);

        String resolvedStoreId = (request.storeId() != null && !request.storeId().isBlank())
                ? request.storeId().trim()
                : UUID.randomUUID().toString();

        if (darkStoreRepository.existsById(resolvedStoreId)) {
            throw new IllegalStateException("Dark store already exists with id: " + resolvedStoreId);
        }

        BigDecimal radius = request.serviceRadiusKm() != null
                ? request.serviceRadiusKm()
                : DEFAULT_RADIUS_KM;

        DarkStore store = DarkStore.builder()
                .storeId(resolvedStoreId)
                .name(request.name().trim())
                .latitude(request.latitude())
                .longitude(request.longitude())
                .serviceRadiusKm(radius)
                .status(StoreStatus.ACTIVE)
                .build();

        DarkStore savedStore = darkStoreRepository.save(store);
        log.info("Registered dark store storeId={}, name={}", savedStore.getStoreId(), savedStore.getName());

        return StoreResponse.from(savedStore);
    }

    private void validateRequest(RegisterStoreRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Store registration request must not be null");
        }
        if (request.name() == null || request.name().isBlank()) {
            throw new IllegalArgumentException("Store name must not be blank");
        }
        if (request.latitude() == null || request.latitude() < -90.0 || request.latitude() > 90.0) {
            throw new IllegalArgumentException("Latitude must be between -90.0 and 90.0");
        }
        if (request.longitude() == null || request.longitude() < -180.0 || request.longitude() > 180.0) {
            throw new IllegalArgumentException("Longitude must be between -180.0 and 180.0");
        }
        if (request.serviceRadiusKm() != null &&
                (request.serviceRadiusKm().compareTo(BigDecimal.ZERO) <= 0
                        || request.serviceRadiusKm().compareTo(new BigDecimal("99.99")) > 0)) {
            throw new IllegalArgumentException("Service radius must be > 0 and <= 99.99 km");
        }
        if (request.storeId() != null && request.storeId().trim().length() > 36) {
            throw new IllegalArgumentException("storeId must be at most 36 characters");
        }
    }
}