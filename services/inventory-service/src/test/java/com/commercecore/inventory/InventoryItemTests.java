package com.commercecore.inventory;

import java.time.Instant;
import java.util.UUID;

import com.commercecore.inventory.infrastructure.persistence.InventoryItem;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InventoryItemTests {

    @ParameterizedTest
    @CsvSource({"-1, 0", "5, -1", "5, 6"})
    void shouldRejectInvalidQuantitiesAtConstruction(int onHand, int reserved) {
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");

        assertThatThrownBy(() -> new InventoryItem(UUID.randomUUID(), UUID.randomUUID(), onHand, reserved,
                timestamp, timestamp)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("0 <= reservedQuantity <= onHandQuantity");
    }
}
