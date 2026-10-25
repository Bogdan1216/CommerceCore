package com.commercecore.catalog.api;

import com.commercecore.catalog.application.CategoryNotFoundException;
import com.commercecore.catalog.application.DuplicateCategorySlugException;
import com.commercecore.catalog.application.DuplicateProductSkuException;
import com.commercecore.catalog.application.DuplicateProductSlugException;
import com.commercecore.catalog.application.InvalidCategoryInputException;
import com.commercecore.catalog.application.InvalidProductInputException;
import com.commercecore.catalog.application.InvalidPaginationException;
import com.commercecore.catalog.application.ProductNotFoundException;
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

    @ExceptionHandler(InvalidPaginationException.class)
    public ProblemDetail handleInvalidPagination(InvalidPaginationException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
        problem.setTitle("Invalid pagination");
        return problem;
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException exception,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (exception.getBindingResult().getTarget() instanceof CreateProductRequest
                || exception.getBindingResult().getTarget() instanceof UpdateProductRequest) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                    "Category ID is required; SKU, name and slug must be nonblank and within their length limits; "
                            + "price must be nonnegative; currency must contain three uppercase ASCII letters.");
            problem.setTitle("Invalid product input");
            return handleExceptionInternal(exception, problem, headers, status, request);
        }
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "Name must be nonblank and at most 120 characters; slug must be nonblank and at most 140 characters.");
        problem.setTitle("Invalid category input");
        return handleExceptionInternal(exception, problem, headers, status, request);
    }

    @ExceptionHandler(InvalidCategoryInputException.class)
    public ProblemDetail handleInvalidCategoryInput(InvalidCategoryInputException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
        problem.setTitle("Invalid category input");
        return problem;
    }

    @ExceptionHandler(DuplicateCategorySlugException.class)
    public ProblemDetail handleDuplicateCategorySlug(DuplicateCategorySlugException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "A category with this slug already exists.");
        problem.setTitle("Duplicate category slug");
        return problem;
    }

    @ExceptionHandler(InvalidProductInputException.class)
    public ProblemDetail handleInvalidProductInput(InvalidProductInputException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
        problem.setTitle("Invalid product input");
        return problem;
    }

    @ExceptionHandler(DuplicateProductSkuException.class)
    public ProblemDetail handleDuplicateProductSku(DuplicateProductSkuException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "A product with this SKU already exists.");
        problem.setTitle("Duplicate product SKU");
        return problem;
    }

    @ExceptionHandler(DuplicateProductSlugException.class)
    public ProblemDetail handleDuplicateProductSlug(DuplicateProductSlugException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "A product with this slug already exists.");
        problem.setTitle("Duplicate product slug");
        return problem;
    }

    @ExceptionHandler(ProductNotFoundException.class)
    public ProblemDetail handleProductNotFound(ProductNotFoundException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND,
                "No product exists with the requested ID.");
        problem.setTitle("Product not found");
        return problem;
    }

    @ExceptionHandler(CategoryNotFoundException.class)
    public ProblemDetail handleCategoryNotFound(CategoryNotFoundException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND,
                "No category exists with the requested ID.");
        problem.setTitle("Category not found");
        return problem;
    }
}
