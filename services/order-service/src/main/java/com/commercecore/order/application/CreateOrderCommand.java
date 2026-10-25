package com.commercecore.order.application;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

// Internal trusted-checkout input, never bound directly to a public HTTP request.
public record CreateOrderCommand(UUID customerId, String currency, List<CreateOrderItemCommand> items) {

    public CreateOrderCommand {
        if (items != null) {
            items = Collections.unmodifiableList(new ArrayList<>(items));
        }
    }
}
