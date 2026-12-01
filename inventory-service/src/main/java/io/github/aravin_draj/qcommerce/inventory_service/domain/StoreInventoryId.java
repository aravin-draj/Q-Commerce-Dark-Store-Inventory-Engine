package io.github.aravin_draj.qcommerce.inventory_service.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.io.Serializable;

@Embeddable
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
public class StoreInventoryId implements Serializable {

    @Column(name = "store_id", length = 36, nullable = false)
    private String storeId;

    @Column(name = "sku_id", length = 50, nullable = false)
    private String skuId;
}