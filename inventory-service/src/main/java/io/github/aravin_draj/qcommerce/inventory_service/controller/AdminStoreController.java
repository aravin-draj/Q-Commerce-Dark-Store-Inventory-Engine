package io.github.aravin_draj.qcommerce.inventory_service.controller;

import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.RegisterStoreRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.StoreResponse;
import io.github.aravin_draj.qcommerce.inventory_service.service.StoreService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/stores")
@RequiredArgsConstructor
public class AdminStoreController {

    private final StoreService storeService;

    @PostMapping
    public ResponseEntity<StoreResponse> registerStore(@Valid @RequestBody RegisterStoreRequest request) {
        StoreResponse response = storeService.registerStore(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }
}