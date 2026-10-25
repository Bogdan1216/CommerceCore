package com.commercecore.inventory.api;

import jakarta.validation.constraints.NotNull;

public record AdjustStockRequest(@NotNull Integer delta) {
}
