package com.commercecore.catalog.application;

import java.util.List;

public record ShoppingIntent(String language, Action action, ShoppingConversation.Filters filters,
        List<Integer> references) {
    public enum Action { SEARCH, NEW_SEARCH, CHEAPER, COMPARE, DETAILS, CLARIFY, ASK_PREFERENCES }

    public ShoppingIntent {
        if (language == null || !List.of("en", "ro").contains(language) || action == null || filters == null
                || references == null || references.size() > 3
                || references.stream().anyMatch(index -> index == null || index < 1 || index > 4)) {
            throw ShoppingAssistantException.invalidInput();
        }
        references = List.copyOf(references);
    }

    @Override
    public String toString() { return "ShoppingIntent[redacted]"; }
}
