package com.commercecore.catalog.application;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.commercecore.catalog.application.ShoppingAssistantException.Reason;
import com.commercecore.catalog.application.ShoppingConversation.Filters;
import com.commercecore.catalog.infrastructure.ai.OpenAiShoppingInterpreter;
import com.commercecore.catalog.infrastructure.persistence.ProductDiscoveryRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ShoppingAssistantService {
    // Independent guard for common explicit ceilings, not a substitute for language interpretation.
    private static final Pattern CEILING = Pattern.compile(
            "(?iu)\\b(?:under|below|maximum|max(?:im)?|sub|până la|pana la|cel mult|buget(?: de)?|budget(?: of)?)\\s*[:=]?\\s*([$€])?\\s*(\\d{1,15}(?:[.,]\\d{1,4})?)\\s*(RON|lei|EUR|USD)?\\b");
    private final OpenAiShoppingInterpreter interpreter;
    private final ProductDiscoveryRepository products;
    private final MeterRegistry meters;

    public ShoppingAssistantService(OpenAiShoppingInterpreter interpreter, ProductDiscoveryRepository products, MeterRegistry meters) {
        this.interpreter = interpreter;
        this.products = products;
        this.meters = meters;
    }

    public record Reply(String status, String reply, String clarification, List<DiscoveryProduct> products,
            Comparison comparison, ShoppingConversation context) { }
    public record Comparison(boolean sameCurrency, UUID cheaperProductId, boolean samePrice) { }

    @Transactional(propagation = Propagation.NEVER)
    public Reply respond(String message, ShoppingConversation suppliedContext) {
        Timer.Sample elapsed = Timer.start(meters);
        try {
            if (message == null || message.isBlank() || message.length() > 1000) throw ShoppingAssistantException.invalidInput();
            ShoppingConversation previous = suppliedContext == null ? ShoppingConversation.empty() : suppliedContext;
            if (previous.turns() >= 8) throw ShoppingAssistantException.invalidInput();
            ShoppingIntent intent = interpreter.interpret(message, previous);
            if (intent.action() == ShoppingIntent.Action.NEW_SEARCH) {
                previous = new ShoppingConversation(previous.language(), new Filters(List.of(), List.of(),
                        previous.filters().minPrice(), previous.filters().maxPrice(), previous.filters().currency()), List.of(), previous.turns());
            }
            Filters filters = enforceExplicitBudget(message, mergePreferences(previous.filters(), intent.filters()));
            Reply result = evaluate(intent, filters, previous);
            outcome(result.status());
            return result;
        } catch (DataAccessException exception) {
            outcome(Reason.CATALOG_UNAVAILABLE.name());
            throw new ShoppingAssistantException(Reason.CATALOG_UNAVAILABLE, exception);
        } catch (ShoppingAssistantException exception) {
            outcome(exception.getReason().name());
            throw exception;
        } finally {
            elapsed.stop(meters.timer("commercecore.catalog.assistant.duration"));
        }
    }

    private Reply evaluate(ShoppingIntent intent, Filters filters, ShoppingConversation previous) {
        boolean ro = intent.language().equals("ro");
        if ((filters.minPrice() != null || filters.maxPrice() != null) && filters.currency() == null) {
            return clarify(intent, filters, previous, ro ? "În ce monedă este bugetul?" : "Which currency is your budget in?");
        }
        if (intent.action() == ShoppingIntent.Action.COMPARE || intent.action() == ShoppingIntent.Action.DETAILS) {
            return describe(intent, filters, previous);
        }
        if (intent.action() == ShoppingIntent.Action.CLARIFY || filters.terms().isEmpty()) {
            return clarify(intent, filters, previous, ro
                    ? "Te pot ajuta cu produse din catalog. Cauți un mouse, o tastatură, căști sau alt tip de produs?"
                    : "I can help with catalog products. Are you looking for a mouse, keyboard, headphones or another product type?");
        }
        if (intent.action() == ShoppingIntent.Action.ASK_PREFERENCES) {
            return clarify(intent, filters, previous, ro
                    ? "Ce preferințe contează pentru tine? Spune-mi și bugetul cu moneda, dacă ai o limită."
                    : "Which preferences matter to you? Include your budget and currency if you have a limit.");
        }
        if (intent.action() == ShoppingIntent.Action.CHEAPER) {
            List<DiscoveryProduct> recent = resolve(previous);
            String currency = filters.currency();
            var comparable = recent.stream().filter(product -> currency == null || product.currency().equals(currency)).toList();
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
        Filters effective = filters;
        // The query and this boundary both enforce hard monetary constraints.
        List<DiscoveryProduct> found = products.search(filters).stream().filter(product -> matchesBudget(product, effective)).toList();
        if (found.isEmpty()) return noMatches(intent, filters, previous);
        String explanation = ro
                ? "Am găsit " + found.size() + " produse în limitele de preț, ordonate după monedă și preț. Descrierile sunt sursa detaliilor; nu presupun alte specificații sau stoc."
                : "Found " + found.size() + " products within your price limits, ordered by currency and price. Descriptions supply the details; other specifications and stock are unknown.";
        return reply("RESULTS", explanation, found, null, intent, filters, previous);
    }

    private Reply describe(ShoppingIntent intent, Filters filters, ShoppingConversation previous) {
        boolean ro = intent.language().equals("ro");
        List<Integer> references = intent.references().isEmpty()
                ? (previous.productIds().size() == 1 ? List.of(1) : List.of()) : intent.references();
        if (references.isEmpty() || references.stream().anyMatch(index -> index > previous.productIds().size())) {
            return clarify(intent, filters, previous, ro ? "La ce produse afișate te referi?" : "Which displayed products do you mean?");
        }
        List<DiscoveryProduct> recent = resolve(previous);
        var selected = references.stream().distinct().map(index -> previous.productIds().get(index - 1))
                .map(id -> recent.stream().filter(product -> product.id().equals(id)).findFirst().orElseThrow()).toList();
        if (intent.action() == ShoppingIntent.Action.DETAILS) {
            return reply("DETAILS", ro
                    ? "Nu pot confirma funcții nedocumentate, inclusiv Bluetooth, doar din termenul wireless. Mai jos este descrierea actuală; specificațiile nu sunt verificate separat."
                    : "Undocumented features, including Bluetooth, cannot be inferred from wireless alone. The current description is below; specifications are not verified separately.",
                    selected, null, intent, filters, previous);
        }
        if (selected.size() < 2) return clarify(intent, filters, previous,
                ro ? "Alege două sau trei produse afișate pentru comparație." : "Choose two or three displayed products to compare.");
        boolean sameCurrency = selected.stream().map(DiscoveryProduct::currency).distinct().count() == 1;
        var minimum = selected.stream().map(DiscoveryProduct::price).min(BigDecimal::compareTo).orElseThrow();
        var cheapest = selected.stream().filter(product -> product.price().compareTo(minimum) == 0).toList();
        Comparison comparison = new Comparison(sameCurrency,
                sameCurrency && cheapest.size() == 1 ? cheapest.getFirst().id() : null,
                sameCurrency && cheapest.size() == selected.size());
        String explanation = sameCurrency
                ? (ro ? "Compară prețurile și descrierile actuale de mai jos. Un preț mai mic nu dovedește o potrivire mai bună; alte specificații sunt necunoscute."
                        : "Compare current prices and descriptions below. A lower price does not prove better suitability; other specifications are unknown.")
                : (ro ? "Monedele diferă. Nu există conversie valutară pentru comparația prețurilor."
                        : "Currencies differ. Currency conversion is unavailable, so prices are not directly comparable.");
        return reply("COMPARISON", explanation, selected, comparison, intent, filters, previous);
    }

    private List<DiscoveryProduct> resolve(ShoppingConversation previous) {
        var recent = products.resolve(previous.productIds());
        if (recent.size() != previous.productIds().size()) throw new ShoppingAssistantException(Reason.STALE_CONTEXT);
        return recent;
    }

    private Filters mergePreferences(Filters previous, Filters update) {
        var terms = Stream.concat(previous.terms().stream(), update.terms().stream())
                .map(group -> group.stream().map(term -> term.toLowerCase(Locale.ROOT)).distinct().sorted().toList())
                .distinct().toList();
        var exclusions = Stream.concat(previous.exclusions().stream(), update.exclusions().stream()).distinct().toList();
        if (terms.size() > 3 || exclusions.size() > 4) throw new ShoppingAssistantException(Reason.INVALID_OUTPUT);
        // A model may tighten, but cannot silently remove or widen established monetary constraints.
        BigDecimal minimum = update.minPrice();
        if (previous.minPrice() != null) minimum = minimum == null ? previous.minPrice() : previous.minPrice().max(minimum);
        BigDecimal maximum = update.maxPrice();
        if (previous.maxPrice() != null) maximum = maximum == null ? previous.maxPrice() : previous.maxPrice().min(maximum);
        return new Filters(terms, exclusions, minimum, maximum,
                previous.currency() == null ? update.currency() : previous.currency());
    }

    private boolean matchesBudget(DiscoveryProduct product, Filters filters) {
        return (filters.currency() == null || product.currency().equals(filters.currency()))
                && (filters.minPrice() == null || product.price().compareTo(filters.minPrice()) >= 0)
                && (filters.maxPrice() == null || product.price().compareTo(filters.maxPrice()) <= 0);
    }

    private Filters enforceExplicitBudget(String message, Filters filters) {
        var matcher = CEILING.matcher(message);
        BigDecimal maximum = filters.maxPrice();
        String currency = filters.currency();
        while (matcher.find()) {
            if (message.substring(0, matcher.start()).stripTrailing().matches("(?isu).*\\b(?:not|nu)")) continue;
            maximum = new BigDecimal(matcher.group(2).replace(',', '.'));
            String stated = matcher.group(3);
            if (stated != null) currency = stated.equalsIgnoreCase("lei") ? "RON" : stated.toUpperCase(Locale.ROOT);
            else if (matcher.group(1) != null) currency = matcher.group(1).equals("$") ? "USD" : "EUR";
        }
        return new Filters(filters.terms(), filters.exclusions(), filters.minPrice(), maximum, currency);
    }

    private Reply clarify(ShoppingIntent intent, Filters filters, ShoppingConversation previous, String question) {
        return new Reply("CLARIFICATION", question, question, List.of(), null,
                new ShoppingConversation(intent.language(), filters, previous.productIds(), previous.turns() + 1));
    }

    private Reply noMatches(ShoppingIntent intent, Filters filters, ShoppingConversation previous) {
        return reply("NO_MATCHES", intent.language().equals("ro")
                ? "Nu am găsit produse în limitele cerute. Poți schimba bugetul sau preferințele."
                : "No catalog products match these limits. Try changing your budget or preferences.",
                List.of(), null, intent, filters, previous);
    }

    private Reply reply(String status, String text, List<DiscoveryProduct> found, Comparison comparison,
            ShoppingIntent intent, Filters filters, ShoppingConversation previous) {
        // Ordinals refer to the last recommendation list, even after comparisons or empty refinements.
        var references = status.equals("RESULTS") ? found.stream().map(DiscoveryProduct::id).toList() : previous.productIds();
        return new Reply(status, text, null, found, comparison,
                new ShoppingConversation(intent.language(), filters, references, previous.turns() + 1));
    }

    private void outcome(String outcome) {
        meters.counter("commercecore.catalog.assistant.outcomes", "outcome", outcome).increment();
    }
}
