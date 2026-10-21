package com.commercecore.catalog.api;

import com.commercecore.catalog.application.CategoryNotFoundException;
import com.commercecore.catalog.application.DuplicateCategorySlugException;
import com.commercecore.catalog.application.InvalidCategoryInputException;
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

    @ExceptionHandler(CategoryNotFoundException.class)
    public ProblemDetail handleCategoryNotFound(CategoryNotFoundException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND,
                "No category exists with the requested ID.");
        problem.setTitle("Category not found");
        return problem;
    }
}
