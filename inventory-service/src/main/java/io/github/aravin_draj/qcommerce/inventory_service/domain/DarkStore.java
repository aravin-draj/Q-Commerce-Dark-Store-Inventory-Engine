package io.github.aravin_draj.qcommerce.inventory_service.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "dark_stores")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DarkStore {

    @Id
    @Column(name = "store_id", length = 36, nullable = false)
    private String storeId;

    @Column(name = "name", length = 100, nullable = false)
    private String name;

    @Column(name = "latitude", nullable = false)
    private Double latitude;

    @Column(name = "longitude", nullable = false)
    private Double longitude;

    @Column(name = "service_radius_km", precision = 4, scale = 2, nullable = false)
    private BigDecimal serviceRadiusKm;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20, nullable = false)
    private StoreStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
        if (this.serviceRadiusKm == null) {
            this.serviceRadiusKm = new BigDecimal("3.00");
        }
        if (this.status == null) {
            this.status = StoreStatus.ACTIVE;
        }
    }
}