package com.commercecore.checkout.api;

import java.net.URI;
import java.util.UUID;

import com.commercecore.checkout.application.GetCheckoutService;
import com.commercecore.checkout.application.InitiateCheckoutService;
import com.commercecore.checkout.domain.CheckoutSession;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/checkouts")
public class CheckoutController {
    private final InitiateCheckoutService initiator;
    private final GetCheckoutService reader;

    public CheckoutController(InitiateCheckoutService initiator, GetCheckoutService reader) {
        this.initiator = initiator;
        this.reader = reader;
    }

    @PostMapping
    public ResponseEntity<CheckoutInitiationResponse> initiate(
            @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody CheckoutRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        InitiateCheckoutService.Result result = initiator.initiate(key, request.cartId(),
                UUID.fromString(jwt.getSubject()), jwt.getTokenValue());
        CheckoutSession session = result.session();
        CheckoutInitiationResponse response = new CheckoutInitiationResponse(session.id(), session.cartId(),
                session.orderId(), session.paymentAttemptId(), result.payment().stripePaymentIntentId(),
                result.payment().clientSecret(), session.amount(), session.currency(), session.status());
        return result.replay() ? ResponseEntity.ok(response)
                : ResponseEntity.created(URI.create("/api/v1/checkouts/" + session.id())).body(response);
    }

    @GetMapping("/{checkoutId}")
    public CheckoutResponse get(@PathVariable UUID checkoutId, @AuthenticationPrincipal Jwt jwt) {
        CheckoutSession session = reader.getForCustomer(checkoutId, UUID.fromString(jwt.getSubject()));
        return new CheckoutResponse(session.id(), session.cartId(), session.orderId(), session.paymentAttemptId(),
                session.amount(), session.currency(), session.status(), session.createdAt(), session.updatedAt());
    }
}
