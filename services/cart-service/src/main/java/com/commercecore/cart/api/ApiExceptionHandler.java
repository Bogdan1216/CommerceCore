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
        problem.setProperty("code", "CART_ITEM_LIMIT_EXCEEDED");
        return problem;
    }

    @ExceptionHandler(CartConsumptionConflictException.class)
    public ProblemDetail handleConsumptionConflict() {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "Purchased quantities cannot be reconciled with this cart consumption.");
        problem.setTitle("Cart consumption conflict");
        problem.setProperty("code", "CART_CONSUMPTION_CONFLICT");
        return problem;
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException exception,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "Required identifiers and a positive item quantity must be provided.");
        problem.setTitle("Invalid cart input");
        problem.setProperty("code", "INVALID_CART_INPUT");
        return handleExceptionInternal(exception, problem, headers, status, request);
    }

    @ExceptionHandler(InvalidCartInputException.class)
    public ProblemDetail handleInvalidInput(InvalidCartInputException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
        problem.setTitle("Invalid cart input");
        problem.setProperty("code", "INVALID_CART_INPUT");
        return problem;
    }

    @ExceptionHandler(InvalidCartQuantityException.class)
    public ProblemDetail handleInvalidQuantity(InvalidCartQuantityException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
        problem.setTitle("Invalid cart quantity");
        problem.setProperty("code", "INVALID_CART_QUANTITY");
        return problem;
    }

    @ExceptionHandler(CartNotFoundException.class)
    public ProblemDetail handleCartNotFound(CartNotFoundException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND,
                "No cart exists with the requested ID.");
        problem.setTitle("Cart not found");
        problem.setProperty("code", "CART_NOT_FOUND");
        return problem;
    }

    @ExceptionHandler(CartItemNotFoundException.class)
    public ProblemDetail handleItemNotFound(CartItemNotFoundException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND,
                "The requested product is not in this cart.");
        problem.setTitle("Cart item not found");
        problem.setProperty("code", "CART_ITEM_NOT_FOUND");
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
