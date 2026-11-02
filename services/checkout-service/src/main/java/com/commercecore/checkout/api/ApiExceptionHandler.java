package com.commercecore.checkout.api;

import com.commercecore.checkout.application.CheckoutConflictException;
import com.commercecore.checkout.application.CheckoutNotFoundException;
import com.commercecore.checkout.application.CheckoutUnavailableException;
import com.commercecore.checkout.application.InvalidCheckoutInputException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {
    @ExceptionHandler(InvalidCheckoutInputException.class)
    public ProblemDetail invalid(InvalidCheckoutInputException exception) {
        return problem(HttpStatus.BAD_REQUEST, "INVALID_CHECKOUT_INPUT", "Invalid checkout input", exception.getMessage());
    }

    @ExceptionHandler(CheckoutConflictException.class)
    public ProblemDetail conflict(CheckoutConflictException exception) {
        ProblemDetail problem = problem(HttpStatus.CONFLICT, "CHECKOUT_CONFLICT", "Checkout conflict", exception.getMessage());
        if (exception.getCheckoutId() != null) {
            problem.setProperty("checkoutId", exception.getCheckoutId());
        }
        return problem;
    }

    @ExceptionHandler(CheckoutUnavailableException.class)
    public ProblemDetail unavailable(CheckoutUnavailableException exception) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "CHECKOUT_UNAVAILABLE", "Checkout unavailable", exception.getMessage());
    }

    @ExceptionHandler(CheckoutNotFoundException.class)
    public ProblemDetail missing() {
        return problem(HttpStatus.NOT_FOUND, "CHECKOUT_NOT_FOUND", "Checkout not found", "No checkout exists with the requested ID");
    }

    private ProblemDetail problem(HttpStatus status, String code, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        problem.setProperty("code", code);
        return problem;
    }

    @Override
    protected ResponseEntity<Object> createResponseEntity(Object body, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        if (body instanceof ProblemDetail problem
                && (problem.getProperties() == null || !problem.getProperties().containsKey("code"))) {
            String code = switch (status.value()) {
                case 400 -> "INVALID_REQUEST";
                case 404 -> "RESOURCE_NOT_FOUND";
                case 405 -> "METHOD_NOT_ALLOWED";
                case 406 -> "NOT_ACCEPTABLE";
                case 413 -> "REQUEST_TOO_LARGE";
                case 415 -> "UNSUPPORTED_MEDIA_TYPE";
                default -> "HTTP_" + status.value();
            };
            problem.setProperty("code", code);
        }
        return super.createResponseEntity(body, headers, status, request);
    }
}
