package com.commercecore.inventory.api;

import com.commercecore.inventory.application.ReservationIdentityConflictException;
import com.commercecore.inventory.application.InvalidInventoryInputException;
import com.commercecore.inventory.application.InventoryItemAlreadyExistsException;
import com.commercecore.inventory.application.InventoryItemNotFoundException;
import com.commercecore.inventory.application.ReservationNotFoundException;
import com.commercecore.inventory.domain.InvalidReservationStateException;
import com.commercecore.inventory.domain.InvalidStockAdjustmentException;
import com.commercecore.inventory.domain.InvalidStockReservationException;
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

    @ExceptionHandler(ReservationIdentityConflictException.class)
    public ProblemDetail handleIdentityConflict() {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "Reservation identity conflicts with the requested operation.");
        problem.setTitle("Reservation identity conflict");
        problem.setProperty("code", "RESERVATION_IDENTITY_CONFLICT");
        return problem;
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException exception,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        String detail;
        if (exception.getBindingResult().getTarget() instanceof AdjustStockRequest) {
            detail = "Delta is required.";
        } else if (exception.getBindingResult().getTarget() instanceof ReserveStockRequest) {
            detail = "Product ID and a positive reservation quantity are required.";
        } else {
            detail = "Product ID and a nonnegative initial on-hand quantity are required.";
        }
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        problem.setTitle("Invalid inventory input");
        problem.setProperty("code", "INVALID_INVENTORY_INPUT");
        return handleExceptionInternal(exception, problem, headers, status, request);
    }

    @ExceptionHandler(InvalidInventoryInputException.class)
    public ProblemDetail handleInvalidInput(InvalidInventoryInputException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
        problem.setTitle("Invalid inventory input");
        problem.setProperty("code", "INVALID_INVENTORY_INPUT");
        return problem;
    }

    @ExceptionHandler(InventoryItemNotFoundException.class)
    public ProblemDetail handleNotFound(InventoryItemNotFoundException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND,
                "No inventory item exists for the requested product.");
        problem.setTitle("Inventory item not found");
        problem.setProperty("code", "INVENTORY_ITEM_NOT_FOUND");
        return problem;
    }

    @ExceptionHandler(InventoryItemAlreadyExistsException.class)
    public ProblemDetail handleAlreadyExists(InventoryItemAlreadyExistsException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "An inventory item already exists for this product.");
        problem.setTitle("Inventory item already exists");
        problem.setProperty("code", "INVENTORY_ITEM_ALREADY_EXISTS");
        return problem;
    }

    @ExceptionHandler(InvalidStockAdjustmentException.class)
    public ProblemDetail handleInvalidAdjustment(InvalidStockAdjustmentException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "The adjustment cannot be applied to the current stock quantities.");
        problem.setTitle("Invalid stock adjustment");
        problem.setProperty("code", "INVALID_STOCK_ADJUSTMENT");
        return problem;
    }

    @ExceptionHandler(ReservationNotFoundException.class)
    public ProblemDetail handleReservationNotFound(ReservationNotFoundException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND,
                "No inventory reservation exists with the requested ID.");
        problem.setTitle("Reservation not found");
        problem.setProperty("code", "RESERVATION_NOT_FOUND");
        return problem;
    }

    @ExceptionHandler(InvalidStockReservationException.class)
    public ProblemDetail handleInvalidStockReservation(InvalidStockReservationException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "The reservation operation conflicts with current stock quantities.");
        problem.setTitle("Invalid stock reservation");
        problem.setProperty("code", "INVALID_STOCK_RESERVATION");
        return problem;
    }

    @ExceptionHandler(InvalidReservationStateException.class)
    public ProblemDetail handleInvalidReservationState(InvalidReservationStateException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "Only an ACTIVE reservation can be released or committed.");
        problem.setTitle("Invalid reservation state");
        problem.setProperty("code", "INVALID_RESERVATION_STATE");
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
