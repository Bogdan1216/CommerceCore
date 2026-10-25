package com.commercecore.checkout.api;

import com.commercecore.checkout.application.CheckoutConflictException;
import com.commercecore.checkout.application.CheckoutNotFoundException;
import com.commercecore.checkout.application.CheckoutUnavailableException;
import com.commercecore.checkout.application.InvalidCheckoutInputException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {
    @ExceptionHandler(InvalidCheckoutInputException.class)
    public ProblemDetail invalid(InvalidCheckoutInputException exception) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid checkout input", exception.getMessage());
    }

    @ExceptionHandler(CheckoutConflictException.class)
    public ProblemDetail conflict(CheckoutConflictException exception) {
        return problem(HttpStatus.CONFLICT, "Checkout conflict", exception.getMessage());
    }

    @ExceptionHandler(CheckoutUnavailableException.class)
    public ProblemDetail unavailable(CheckoutUnavailableException exception) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "Checkout unavailable", exception.getMessage());
    }

    @ExceptionHandler(CheckoutNotFoundException.class)
    public ProblemDetail missing() {
        return problem(HttpStatus.NOT_FOUND, "Checkout not found", "No checkout exists with the requested ID");
    }

    private ProblemDetail problem(HttpStatus status, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        return problem;
    }
}
