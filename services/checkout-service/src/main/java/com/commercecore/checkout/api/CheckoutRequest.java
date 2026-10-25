package com.commercecore.checkout.api;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

public record CheckoutRequest(@NotNull UUID cartId) { }
