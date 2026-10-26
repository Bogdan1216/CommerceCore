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
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Identity operation failed",
                "The identity operation could not be completed.");
    }

    @ExceptionHandler(AuthenticationFailedException.class)
    public ResponseEntity<ProblemDetail> unauthenticated() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(problem(HttpStatus.UNAUTHORIZED, "Authentication failed", "Authentication credentials are invalid."));
    }

    @ExceptionHandler(NotificationContactNotFoundException.class)
    public ProblemDetail missingNotificationContact() {
        return problem(HttpStatus.NOT_FOUND, "Notification contact not found", "No notification contact exists for the requested user.");
    }

    @ExceptionHandler(DuplicateEmailException.class)
    public ProblemDetail duplicate() {
        return problem(HttpStatus.CONFLICT, "Email already registered", "An identity with this email already exists.");
    }

    @ExceptionHandler(InvalidIdentityInputException.class)
    public ProblemDetail invalid(InvalidIdentityInputException exception) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid identity input", exception.getMessage());
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException exception,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return handleExceptionInternal(exception, problem(HttpStatus.BAD_REQUEST, "Invalid identity input",
                "Required identity input is missing or invalid."), headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException exception,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return handleExceptionInternal(exception, problem(HttpStatus.BAD_REQUEST, "Invalid identity input",
                "The request body is malformed or contains unsupported fields."), headers, status, request);
    }

    private ProblemDetail problem(HttpStatus status, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        return problem;
    }
}
