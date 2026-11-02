package com.commercecore.catalog.api;

import com.commercecore.catalog.application.CategoryNotFoundException;
import com.commercecore.catalog.application.CategoryInUseException;
import com.commercecore.catalog.application.DuplicateCategorySlugException;
import com.commercecore.catalog.application.DuplicateProductSkuException;
import com.commercecore.catalog.application.DuplicateProductSlugException;
import com.commercecore.catalog.application.InvalidCategoryInputException;
import com.commercecore.catalog.application.InvalidProductInputException;
import com.commercecore.catalog.application.InvalidPaginationException;
import com.commercecore.catalog.application.ProductNotFoundException;
import com.commercecore.catalog.application.ShoppingAssistantException;
import com.commercecore.catalog.application.ShoppingAssistantException.Reason;
import org.springframework.http.CacheControl;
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

    @ExceptionHandler(ShoppingAssistantException.class)
    public ResponseEntity<ProblemDetail> handleShoppingAssistant(ShoppingAssistantException exception) {
        HttpStatus status = switch (exception.getReason()) {
            case INVALID_INPUT -> HttpStatus.BAD_REQUEST;
            case UNAVAILABLE, CATALOG_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
            case STALE_CONTEXT -> HttpStatus.CONFLICT;
            case TIMEOUT -> HttpStatus.GATEWAY_TIMEOUT;
            case INVALID_OUTPUT -> HttpStatus.BAD_GATEWAY;
            case BUSY -> HttpStatus.TOO_MANY_REQUESTS;
        };
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status,
                exception.getReason() == Reason.INVALID_INPUT
                        ? "Use a nonblank message up to 1000 characters and bounded shopping context; reset after eight turns."
                        : exception.getReason() == Reason.STALE_CONTEXT
                                ? "A previously displayed product no longer exists. Start a new product search."
                                : "The shopping assistant is temporarily unavailable. You can continue browsing the catalog.");
        problem.setTitle("Shopping assistant request");
        problem.setProperty("code", "AI_" + exception.getReason().name());
        var response = ResponseEntity.status(status).cacheControl(CacheControl.noStore());
        if (status == HttpStatus.TOO_MANY_REQUESTS) response.header("Retry-After", "12");
        return response.body(problem);
    }

    @ExceptionHandler(CategoryInUseException.class)
    public ProblemDetail handleCategoryInUse() {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "A category containing products cannot be deleted.");
        problem.setTitle("Category in use");
        problem.setProperty("code", "CATEGORY_IN_USE");
        return problem;
    }

    @ExceptionHandler(InvalidPaginationException.class)
    public ProblemDetail handleInvalidPagination(InvalidPaginationException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
        problem.setTitle("Invalid pagination");
        problem.setProperty("code", "INVALID_PAGINATION");
        return problem;
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException exception,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (exception.getBindingResult().getTarget() instanceof ShoppingAssistantController.Message) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                    "Message must be nonblank and at most 1000 characters.");
            problem.setProperty("code", "AI_INVALID_INPUT");
            return handleExceptionInternal(exception, problem, headers, status, request);
        }
        if (exception.getBindingResult().getTarget() instanceof CreateProductRequest
                || exception.getBindingResult().getTarget() instanceof UpdateProductRequest) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                    "Category ID is required; SKU, name and slug must be nonblank and within their length limits; "
                            + "price must be nonnegative; currency must contain three uppercase ASCII letters.");
            problem.setTitle("Invalid product input");
            problem.setProperty("code", "INVALID_PRODUCT_INPUT");
            return handleExceptionInternal(exception, problem, headers, status, request);
        }
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "Name must be nonblank and at most 120 characters; slug must be nonblank and at most 140 characters.");
        problem.setTitle("Invalid category input");
        problem.setProperty("code", "INVALID_CATEGORY_INPUT");
        return handleExceptionInternal(exception, problem, headers, status, request);
    }

    @ExceptionHandler(InvalidCategoryInputException.class)
    public ProblemDetail handleInvalidCategoryInput(InvalidCategoryInputException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
        problem.setTitle("Invalid category input");
        problem.setProperty("code", "INVALID_CATEGORY_INPUT");
        return problem;
    }

    @ExceptionHandler(DuplicateCategorySlugException.class)
    public ProblemDetail handleDuplicateCategorySlug(DuplicateCategorySlugException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "A category with this slug already exists.");
        problem.setTitle("Duplicate category slug");
        problem.setProperty("code", "DUPLICATE_CATEGORY_SLUG");
        return problem;
    }

    @ExceptionHandler(InvalidProductInputException.class)
    public ProblemDetail handleInvalidProductInput(InvalidProductInputException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
        problem.setTitle("Invalid product input");
        problem.setProperty("code", "INVALID_PRODUCT_INPUT");
        return problem;
    }

    @ExceptionHandler(DuplicateProductSkuException.class)
    public ProblemDetail handleDuplicateProductSku(DuplicateProductSkuException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "A product with this SKU already exists.");
        problem.setTitle("Duplicate product SKU");
        problem.setProperty("code", "DUPLICATE_PRODUCT_SKU");
        return problem;
    }

    @ExceptionHandler(DuplicateProductSlugException.class)
    public ProblemDetail handleDuplicateProductSlug(DuplicateProductSlugException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "A product with this slug already exists.");
        problem.setTitle("Duplicate product slug");
        problem.setProperty("code", "DUPLICATE_PRODUCT_SLUG");
        return problem;
    }

    @ExceptionHandler(ProductNotFoundException.class)
    public ProblemDetail handleProductNotFound(ProductNotFoundException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND,
                "No product exists with the requested ID.");
        problem.setTitle("Product not found");
        problem.setProperty("code", "PRODUCT_NOT_FOUND");
        return problem;
    }

    @ExceptionHandler(CategoryNotFoundException.class)
    public ProblemDetail handleCategoryNotFound(CategoryNotFoundException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND,
                "No category exists with the requested ID.");
        problem.setTitle("Category not found");
        problem.setProperty("code", "CATEGORY_NOT_FOUND");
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
