package com.commercecore.payment.api;

import com.commercecore.payment.application.PaymentAttemptNotFoundException;
import com.commercecore.payment.application.stripe.InvalidStripeWebhookException;
import com.commercecore.payment.application.stripe.StripeIntegrityException;
import com.commercecore.payment.infrastructure.stripe.StripeConfigurationException;
import com.commercecore.payment.domain.InvalidPaymentInputException;
import com.commercecore.payment.domain.InvalidPaymentStateException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(InvalidStripeWebhookException.class)
    public ProblemDetail handleInvalidWebhook(InvalidStripeWebhookException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid Stripe webhook.");
        problem.setTitle("Invalid Stripe webhook");
        return problem;
    }

    @ExceptionHandler(StripeIntegrityException.class)
    public ProblemDetail handleIntegrityConflict(StripeIntegrityException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "The Stripe event could not be reconciled with the payment attempt.");
        problem.setTitle("Payment reconciliation conflict");
        return problem;
    }

    @ExceptionHandler(StripeConfigurationException.class)
    public ProblemDetail handleStripeUnavailable(StripeConfigurationException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "Stripe functionality is not configured.");
        problem.setTitle("Stripe unavailable");
        return problem;
    }

    @ExceptionHandler(PaymentAttemptNotFoundException.class)
    public ProblemDetail handleNotFound(PaymentAttemptNotFoundException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND,
                "No payment attempt exists with the requested ID.");
        problem.setTitle("Payment attempt not found");
        return problem;
    }

    @ExceptionHandler(InvalidPaymentInputException.class)
    public ProblemDetail handleInvalidInput(InvalidPaymentInputException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "The payment input is invalid.");
        problem.setTitle("Invalid payment input");
        return problem;
    }

    @ExceptionHandler(InvalidPaymentStateException.class)
    public ProblemDetail handleInvalidState(InvalidPaymentStateException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "Only a pending payment attempt can transition to a terminal state.");
        problem.setTitle("Invalid payment state");
        return problem;
    }
}
