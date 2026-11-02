package com.commercecore.catalog.application;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

import com.commercecore.catalog.application.ShoppingConversation.Filters;
import com.commercecore.catalog.infrastructure.ai.OpenAiShoppingInterpreter;
import com.commercecore.catalog.infrastructure.persistence.ProductDiscoveryRepository;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ShoppingAssistantService {
    // A second deterministic guard for common explicit hard ceilings, independent of model interpretation.
    private static final Pattern CEILING = Pattern.compile(
            "(?iu)\\b(?:under|below|maximum|max(?:im)?|sub|până la|pana la|cel mult|buget(?: de)?|budget(?: of)?)\\s*[:=]?\\s*(\\d{1,15}(?:[.,]\\d{1,4})?)\\s*(RON|lei|EUR|USD)?\\b");
    private final OpenAiShoppingInterpreter interpreter;
    private final ProductDiscoveryRepository products;

    public ShoppingAssistantService(OpenAiShoppingInterpreter interpreter, ProductDiscoveryRepository products) {
        this.interpreter = interpreter;
        this.products = products;
    }

    public record Reply(String status, String reply, String clarification, List<DiscoveryProduct> products,
            Comparison comparison, ShoppingConversation context) { }
    public record Comparison(boolean sameCurrency, UUID cheaperProductId, boolean samePrice) { }

    @Transactional(propagation = Propagation.NEVER)
    public Reply respond(String message, ShoppingConversation suppliedContext) {
        if (message == null || message.isBlank() || message.length() > 1000) throw ShoppingAssistantException.invalidInput();
        ShoppingConversation context = suppliedContext == null ? ShoppingConversation.empty() : suppliedContext;
        if (context.turns() >= 8) throw ShoppingAssistantException.invalidInput();
        ShoppingIntent intent = interpreter.interpret(message, context);
        Filters filters = enforceExplicitBudget(message, intent.filters());
        try {
            return respond(intent, filters, context);
        } catch (DataAccessException exception) {
            throw new ShoppingAssistantException(ShoppingAssistantException.Reason.UNAVAILABLE, exception);
        }
    }

    private Reply respond(ShoppingIntent intent, Filters filters, ShoppingConversation previous) {
        boolean ro = intent.language().equals("ro");
        if ((filters.minPrice() != null || filters.maxPrice() != null) && filters.currency() == null) {
            return clarify(intent, filters, previous, ro ? "În ce monedă este bugetul?" : "Which currency is your budget in?");
        }
        List<DiscoveryProduct> recent = products.resolve(previous.productIds());
        if (recent.size() != previous.productIds().stream().distinct().count()) throw ShoppingAssistantException.invalidInput();
        if (intent.action() == ShoppingIntent.Action.COMPARE || intent.action() == ShoppingIntent.Action.DETAILS) {
            List<Integer> references = intent.references().isEmpty()
                    ? (previous.productIds().size() == 1 ? List.of(1) : List.of()) : intent.references();
            if (references.isEmpty() || references.stream().anyMatch(index -> index > previous.productIds().size())) {
                return clarify(intent, filters, previous, ro ? "La ce produse te referi?" : "Which displayed products do you mean?");
            }
            List<DiscoveryProduct> selected = references.stream().distinct().map(index -> previous.productIds().get(index - 1))
                    .map(id -> recent.stream().filter(product -> product.id().equals(id)).findFirst().orElseThrow()).toList();
            if (intent.action() == ShoppingIntent.Action.DETAILS) {
                return reply("DETAILS", ro
                        ? "Acestea sunt datele actuale din catalog. Specificațiile nu sunt verificate separat; descrierea nu dovedește automat o funcție solicitată."
                        : "These are current catalog facts. Specifications are not verified separately; a description does not automatically establish a requested feature.",
                        null, selected, null, intent, filters, previous);
            }
            if (selected.size() != 2) return clarify(intent, filters, previous,
                    ro ? "Alege două produse afișate pentru comparație." : "Choose two displayed products to compare.");
            var first = selected.get(0);
            var second = selected.get(1);
            boolean sameCurrency = first.currency().equals(second.currency());
            int priceOrder = first.price().compareTo(second.price());
            Comparison comparison = new Comparison(sameCurrency,
                    sameCurrency && priceOrder != 0 ? (priceOrder < 0 ? first.id() : second.id()) : null,
                    sameCurrency && priceOrder == 0);
            String explanation = sameCurrency
                    ? (ro ? "Compară prețurile și descrierile actuale de mai jos; nu presupun alte specificații."
                            : "Compare the current prices and descriptions below; other specifications are unknown.")
                    : (ro ? "Monedele diferă. Nu există conversie valutară pentru comparația prețurilor."
                            : "Currencies differ. Currency conversion is unavailable, so prices are not directly comparable.");
            return reply("COMPARISON", explanation, null, selected, comparison, intent, filters, previous);
        }
        if (intent.action() == ShoppingIntent.Action.CLARIFY || filters.terms().isEmpty()) {
            return clarify(intent, filters, previous, ro ? "Ce tip de produs cauți și ce preferințe ai?"
                    : "What kind of product are you looking for, and what matters to you?");
        }
        if (intent.action() == ShoppingIntent.Action.CHEAPER) {
            String requestedCurrency = filters.currency();
            List<DiscoveryProduct> comparable = recent.stream()
                    .filter(product -> requestedCurrency == null || product.currency().equals(requestedCurrency)).toList();
            if (comparable.isEmpty() || comparable.stream().map(DiscoveryProduct::currency).distinct().count() != 1) {
                return clarify(intent, filters, previous, ro ? "Alege întâi un produs și o monedă."
                        : "First choose a displayed product and currency.");
            }
            BigDecimal ceiling = comparable.stream().map(DiscoveryProduct::price).min(BigDecimal::compareTo).orElseThrow()
                    .subtract(new BigDecimal("0.0001"));
            if (ceiling.signum() < 0 || (filters.minPrice() != null && filters.minPrice().compareTo(ceiling) > 0)) {
                return noMatches(intent, filters, previous);
            }
            filters = new Filters(filters.terms(), filters.exclusions(), filters.minPrice(),
                    filters.maxPrice() == null ? ceiling : filters.maxPrice().min(ceiling), comparable.getFirst().currency());
        }
        List<DiscoveryProduct> found = products.search(filters);
        // Defence in depth: the repository and this boundary independently enforce monetary constraints.
        Filters effective = filters;
        found = found.stream().filter(product -> matchesBudget(product, effective)).toList();
        if (found.isEmpty()) return noMatches(intent, filters, previous);
        return reply("RESULTS", ro
                ? "Aceste produse corespund textului din catalog și limitelor de preț. Verifică descrierile; nu presupun specificații, stoc sau potrivire personală."
                : "These products match catalog text and price limits. Check the descriptions; specifications, stock and personal suitability are not assumed.",
                null, found, null, intent, filters, previous);
    }

    private boolean matchesBudget(DiscoveryProduct product, Filters filters) {
        return (filters.currency() == null || product.currency().equals(filters.currency()))
                && (filters.minPrice() == null || product.price().compareTo(filters.minPrice()) >= 0)
                && (filters.maxPrice() == null || product.price().compareTo(filters.maxPrice()) <= 0);
    }

    private Filters enforceExplicitBudget(String message, Filters filters) {
        var matcher = CEILING.matcher(message);
        if (!matcher.find()) return filters;
        if (message.substring(0, matcher.start()).stripTrailing().matches("(?isu).*\\b(?:not|nu)")) return filters;
        BigDecimal maximum = new BigDecimal(matcher.group(1).replace(',', '.'));
        String currency = matcher.group(2);
        if (currency != null) currency = currency.equalsIgnoreCase("lei") ? "RON" : currency.toUpperCase(Locale.ROOT);
        return new Filters(filters.terms(), filters.exclusions(), filters.minPrice(), maximum,
                currency == null ? filters.currency() : currency);
    }

    private Reply clarify(ShoppingIntent intent, Filters filters, ShoppingConversation previous, String question) {
        return new Reply("CLARIFICATION", question, question, List.of(), null,
                new ShoppingConversation(intent.language(), filters, previous.productIds(), previous.turns() + 1));
    }

    private Reply noMatches(ShoppingIntent intent, Filters filters, ShoppingConversation previous) {
        return reply("NO_MATCHES", intent.language().equals("ro")
                ? "Nu am găsit produse în limitele cerute. Poți schimba bugetul sau preferințele."
                : "No catalog products match these limits. Try changing your budget or preferences.",
                null, List.of(), null, intent, filters, previous);
    }

    private Reply reply(String status, String text, String clarification, List<DiscoveryProduct> found,
            Comparison comparison, ShoppingIntent intent, Filters filters, ShoppingConversation previous) {
        return new Reply(status, text, clarification, found, comparison,
                new ShoppingConversation(intent.language(), filters, found.stream().map(DiscoveryProduct::id).toList(), previous.turns() + 1));
    }
}
