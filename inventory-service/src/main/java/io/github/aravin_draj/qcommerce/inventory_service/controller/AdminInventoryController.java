package io.github.aravin_draj.qcommerce.inventory_service.controller;

import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.AdjustStockRequest;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.InventoryResponse;
import io.github.aravin_draj.qcommerce.inventory_service.domain.dto.RestockRequest;
import io.github.aravin_draj.qcommerce.inventory_service.service.InventoryService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/inventory")
@RequiredArgsConstructor
public class AdminInventoryController {

    private final InventoryService inventoryService;

    @PostMapping("/restock")
    public ResponseEntity<InventoryResponse> restock(@Valid @RequestBody RestockRequest request) {
        InventoryResponse response = inventoryService.restock(request);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/adjust")
    public ResponseEntity<InventoryResponse> adjust(@Valid @RequestBody AdjustStockRequest request) {
        InventoryResponse response = inventoryService.adjust(request);
        return ResponseEntity.ok(response);
    }
}