package com.commercecore.inventory;

import java.time.Instant;
import java.util.UUID;

import com.commercecore.inventory.domain.InvalidStockReservationException;
import com.commercecore.inventory.infrastructure.persistence.InventoryItem;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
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

    @ParameterizedTest
    @CsvSource({"reserve, 0", "reserve, -1", "reserve, 8", "release, 0", "release, -1", "release, 4",
            "commit, 0", "commit, -1", "commit, 4"})
    void shouldRejectInvalidReservationOperationWithoutMutatingItem(String operation, int quantity) {
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        InventoryItem item = new InventoryItem(UUID.randomUUID(), UUID.randomUUID(), 10, 3, timestamp, timestamp);

        assertThatThrownBy(() -> {
            switch (operation) {
                case "reserve" -> item.reserve(quantity);
                case "release" -> item.release(quantity);
                case "commit" -> item.commitReserved(quantity);
                default -> throw new AssertionError("Unknown operation: " + operation);
            }
        }).isInstanceOf(InvalidStockReservationException.class);
        assertThat(item.getOnHandQuantity()).isEqualTo(10);
        assertThat(item.getReservedQuantity()).isEqualTo(3);
        assertThat(item.getUpdatedAt()).isEqualTo(timestamp);
    }
}
