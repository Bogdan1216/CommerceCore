package com.commercecore.order.api;

import com.commercecore.order.application.OrderNotFoundException;
import com.commercecore.order.domain.InvalidOrderInputException;
import com.commercecore.order.domain.InvalidOrderStateException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(OrderNotFoundException.class)
    public ProblemDetail handleNotFound(OrderNotFoundException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND,
                "No order exists with the requested ID.");
        problem.setTitle("Order not found");
        return problem;
    }

    @ExceptionHandler(InvalidOrderInputException.class)
    public ProblemDetail handleInvalidInput(InvalidOrderInputException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "The order input is invalid.");
        problem.setTitle("Invalid order input");
        return problem;
    }

    @ExceptionHandler(InvalidOrderStateException.class)
    public ProblemDetail handleInvalidState(InvalidOrderStateException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "Only a created order can be cancelled.");
        problem.setTitle("Invalid order state");
        return problem;
    }
}
