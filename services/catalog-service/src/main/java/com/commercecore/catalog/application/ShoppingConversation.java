package com.commercecore.catalog.application;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Bounded, untrusted shopping preferences; never an authorization or product-data source. */
public record ShoppingConversation(String language, Filters filters, List<UUID> productIds, int turns) {
    public ShoppingConversation {
        if (language == null || !List.of("en", "ro").contains(language) || filters == null || productIds == null
                || productIds.size() > 4 || productIds.stream().anyMatch(java.util.Objects::isNull)
                || productIds.stream().distinct().count() != productIds.size() || turns < 0 || turns > 8) {
            throw ShoppingAssistantException.invalidInput();
        }
        productIds = List.copyOf(productIds);
    }

    public static ShoppingConversation empty() {
        return new ShoppingConversation("en", new Filters(List.of(), List.of(), null, null, null), List.of(), 0);
    }

    @Override
    public String toString() { return "ShoppingConversation[redacted]"; }

    public record Filters(List<List<String>> terms, List<String> exclusions,
            BigDecimal minPrice, BigDecimal maxPrice, String currency) {
        public Filters {
            if (terms == null || terms.size() > 3 || exclusions == null || exclusions.size() > 4
                    || terms.stream().anyMatch(group -> group == null || group.isEmpty() || group.size() > 3
                            || group.stream().anyMatch(Filters::invalidTerm))
                    || exclusions.stream().anyMatch(Filters::invalidTerm)
                    || invalidAmount(minPrice) || invalidAmount(maxPrice)
                    || (minPrice != null && maxPrice != null && minPrice.compareTo(maxPrice) > 0)
                    || (currency != null && !currency.matches("[A-Z]{3}"))) {
                throw ShoppingAssistantException.invalidInput();
            }
            terms = terms.stream().map(List::copyOf).toList();
            exclusions = List.copyOf(exclusions);
        }

        private static boolean invalidTerm(String term) {
            return term == null || term.isBlank() || term.length() > 80;
        }

        private static boolean invalidAmount(BigDecimal amount) {
            return amount != null && (amount.signum() < 0 || amount.scale() > 4
                    || (long) amount.precision() - amount.scale() > 15);
        }

        @Override
        public String toString() { return "Filters[redacted]"; }
    }
}
