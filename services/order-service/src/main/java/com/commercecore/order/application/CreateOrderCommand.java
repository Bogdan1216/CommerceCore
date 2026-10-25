package com.commercecore.order.application;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

// Internal trusted-checkout input, never bound directly to a public HTTP request.
public record CreateOrderCommand(String currency, List<CreateOrderItemCommand> items) {

    public CreateOrderCommand {
        if (items != null) {
            items = Collections.unmodifiableList(new ArrayList<>(items));
        }
    }
}
