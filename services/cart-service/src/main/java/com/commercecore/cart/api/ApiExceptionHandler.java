package com.commercecore.cart.api;

import com.commercecore.cart.application.CartNotFoundException;
import com.commercecore.cart.application.InvalidCartInputException;
import com.commercecore.cart.domain.CartItemNotFoundException;
import com.commercecore.cart.domain.CartItemLimitExceededException;
import com.commercecore.cart.domain.InvalidCartQuantityException;
import com.commercecore.cart.domain.CartConsumptionConflictException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(CartItemLimitExceededException.class)
    public ProblemDetail handleItemLimit(CartItemLimitExceededException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
        problem.setTitle("Cart item limit exceeded");
        return problem;
    }

    @ExceptionHandler(CartConsumptionConflictException.class)
    public ProblemDetail handleConsumptionConflict() {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "Purchased quantities cannot be reconciled with this cart consumption.");
        problem.setTitle("Cart consumption conflict");
        return problem;
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException exception,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "Required identifiers and a positive item quantity must be provided.");
        problem.setTitle("Invalid cart input");
        return handleExceptionInternal(exception, problem, headers, status, request);
    }

    @ExceptionHandler(InvalidCartInputException.class)
    public ProblemDetail handleInvalidInput(InvalidCartInputException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
        problem.setTitle("Invalid cart input");
        return problem;
    }

    @ExceptionHandler(InvalidCartQuantityException.class)
    public ProblemDetail handleInvalidQuantity(InvalidCartQuantityException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
        problem.setTitle("Invalid cart quantity");
        return problem;
    }

    @ExceptionHandler(CartNotFoundException.class)
    public ProblemDetail handleCartNotFound(CartNotFoundException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND,
                "No cart exists with the requested ID.");
        problem.setTitle("Cart not found");
        return problem;
    }

    @ExceptionHandler(CartItemNotFoundException.class)
    public ProblemDetail handleItemNotFound(CartItemNotFoundException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND,
                "The requested product is not in this cart.");
        problem.setTitle("Cart item not found");
        return problem;
    }
}
