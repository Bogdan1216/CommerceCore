package com.commercecore.inventory.api;

import com.commercecore.inventory.application.InvalidInventoryInputException;
import com.commercecore.inventory.application.InventoryItemAlreadyExistsException;
import com.commercecore.inventory.application.InventoryItemNotFoundException;
import com.commercecore.inventory.domain.InvalidStockAdjustmentException;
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

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException exception,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        String detail = exception.getBindingResult().getTarget() instanceof AdjustStockRequest
                ? "Delta is required."
                : "Product ID and a nonnegative initial on-hand quantity are required.";
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        problem.setTitle("Invalid inventory input");
        return handleExceptionInternal(exception, problem, headers, status, request);
    }

    @ExceptionHandler(InvalidInventoryInputException.class)
    public ProblemDetail handleInvalidInput(InvalidInventoryInputException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
        problem.setTitle("Invalid inventory input");
        return problem;
    }

    @ExceptionHandler(InventoryItemNotFoundException.class)
    public ProblemDetail handleNotFound(InventoryItemNotFoundException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND,
                "No inventory item exists for the requested product.");
        problem.setTitle("Inventory item not found");
        return problem;
    }

    @ExceptionHandler(InventoryItemAlreadyExistsException.class)
    public ProblemDetail handleAlreadyExists(InventoryItemAlreadyExistsException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "An inventory item already exists for this product.");
        problem.setTitle("Inventory item already exists");
        return problem;
    }

    @ExceptionHandler(InvalidStockAdjustmentException.class)
    public ProblemDetail handleInvalidAdjustment(InvalidStockAdjustmentException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "The adjustment cannot be applied to the current stock quantities.");
        problem.setTitle("Invalid stock adjustment");
        return problem;
    }
}
