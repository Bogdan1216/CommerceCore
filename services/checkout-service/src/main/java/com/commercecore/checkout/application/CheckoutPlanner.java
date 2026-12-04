package com.commercecore.checkout.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.commercecore.checkout.domain.CheckoutLine;
import com.commercecore.checkout.infrastructure.http.CartClient;
import com.commercecore.checkout.infrastructure.http.CatalogClient;
import org.springframework.stereotype.Component;

@Component
public class CheckoutPlanner {
    public record Plan(List<CheckoutLine> lines, BigDecimal amount, String currency) {
        public Plan {
            lines = List.copyOf(lines);
        }
    }

    private final CartClient carts;
    private final CatalogClient catalog;

    public CheckoutPlanner(CartClient carts, CatalogClient catalog) {
        this.carts = carts;
        this.catalog = catalog;
    }

    public Plan plan(UUID cartId, String bearerToken) {
        CartClient.Cart cart = carts.get(cartId, bearerToken);
        if (cart.items().isEmpty()) {
            throw new CheckoutConflictException("An empty cart cannot be checked out");
        }
        List<CheckoutLine> lines = new ArrayList<>();
        Set<UUID> products = new HashSet<>();
        String currency = null;
        BigDecimal total = BigDecimal.ZERO;
        for (CartClient.Item item : cart.items()) {
            if (item == null || item.productId() == null || item.quantity() <= 0 || !products.add(item.productId())) {
                throw new CheckoutUnavailableException("Cart returned invalid quantities or duplicate products");
            }
            CatalogClient.Product product = catalog.get(item.productId());
            validateProduct(product);
            if (currency != null && !currency.equals(product.currency())) {
                throw new MixedCheckoutCurrencyException("Checkout supports one currency only");
            }
            currency = product.currency();
            total = total.add(product.price().multiply(BigDecimal.valueOf(item.quantity())));
            lines.add(new CheckoutLine(UUID.randomUUID(), product.id(), product.name(), product.price(),
                    item.quantity(), UUID.randomUUID(), item.revision()));
        }
        requireExactMoney(total);
        if (total.signum() <= 0) {
            throw new CheckoutConflictException("Checkout requires a strictly positive payable amount");
        }
        lines.sort(Comparator.comparing(line -> line.productId().toString()));
        return new Plan(lines, total, currency);
    }

    private void validateProduct(CatalogClient.Product product) {
        if (product.name() == null || product.name().isBlank() || product.name().length() > 180
                || product.price() == null || product.price().signum() < 0
                || product.currency() == null || !product.currency().matches("[A-Z]{3}")) {
            throw new CheckoutUnavailableException("Catalog returned an invalid commercial snapshot");
        }
        requireExactMoney(product.price());
    }

    private void requireExactMoney(BigDecimal amount) {
        try {
            if (amount.setScale(4, RoundingMode.UNNECESSARY).precision() > 19) {
                throw new CheckoutConflictException("Checkout amount exceeds NUMERIC(19,4)");
            }
        } catch (ArithmeticException exception) {
            throw new CheckoutConflictException("Checkout amount cannot be represented without rounding", exception);
        }
    }
}
