package com.commercecore.identity.api;

import com.commercecore.identity.application.AuthenticationFailedException;
import com.commercecore.identity.application.DuplicateEmailException;
import com.commercecore.identity.application.InvalidIdentityInputException;
import com.commercecore.identity.application.NotificationContactNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {
    private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(DataAccessException.class)
    public ProblemDetail persistenceFailure() {
        // PostgreSQL exception details can include credential-bearing failing rows.
        LOG.error("Identity persistence operation failed");
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "IDENTITY_OPERATION_FAILED", "Identity operation failed",
                "The identity operation could not be completed.");
    }

    @ExceptionHandler(AuthenticationFailedException.class)
    public ResponseEntity<ProblemDetail> unauthenticated() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(problem(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_FAILED", "Authentication failed", "Authentication credentials are invalid."));
    }

    @ExceptionHandler(NotificationContactNotFoundException.class)
    public ProblemDetail missingNotificationContact() {
        return problem(HttpStatus.NOT_FOUND, "NOTIFICATION_CONTACT_NOT_FOUND", "Notification contact not found", "No notification contact exists for the requested user.");
    }

    @ExceptionHandler(DuplicateEmailException.class)
    public ProblemDetail duplicate() {
        return problem(HttpStatus.CONFLICT, "DUPLICATE_EMAIL", "Email already registered", "An identity with this email already exists.");
    }

    @ExceptionHandler(InvalidIdentityInputException.class)
    public ProblemDetail invalid(InvalidIdentityInputException exception) {
        return problem(HttpStatus.BAD_REQUEST, "INVALID_IDENTITY_INPUT", "Invalid identity input", exception.getMessage());
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException exception,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return handleExceptionInternal(exception, problem(HttpStatus.BAD_REQUEST, "INVALID_IDENTITY_INPUT", "Invalid identity input",
                "Required identity input is missing or invalid."), headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException exception,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return handleExceptionInternal(exception, problem(HttpStatus.BAD_REQUEST, "INVALID_IDENTITY_INPUT", "Invalid identity input",
                "The request body is malformed or contains unsupported fields."), headers, status, request);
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
